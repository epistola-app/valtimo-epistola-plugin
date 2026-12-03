/*
 * Copyright 2025 Epistola.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * SPDX-License-Identifier: EUPL-1.2
 */
package app.epistola.valtimo.service.admin;

import app.epistola.valtimo.action.generate.GenerateDocumentActionConfiguration;
import app.epistola.valtimo.action.generate.GenerateDocumentActionConfiguration.LiteralScalar;
import app.epistola.valtimo.action.generate.GenerateDocumentActionConfigurationRegistry;
import app.epistola.valtimo.deploy.EpistolaCatalogSyncService;
import app.epistola.valtimo.deployment.EpistolaProcessDefinitionValidator;
import app.epistola.valtimo.domain.CatalogInfo;
import app.epistola.valtimo.domain.CatalogReleases;
import app.epistola.valtimo.domain.CatalogRef;
import app.epistola.valtimo.domain.GenerationJobDetail;
import app.epistola.valtimo.domain.GenerationJobStatus;
import app.epistola.valtimo.domain.TemplateInfo;
import app.epistola.valtimo.domain.VariantInfo;
import app.epistola.valtimo.service.EpistolaApiException;
import app.epistola.valtimo.service.EpistolaService;
import app.epistola.valtimo.service.completion.EpistolaMessageCorrelationService;
import app.epistola.valtimo.service.versioncheck.VersionCheckService;

import app.epistola.valtimo.domain.EpistolaProcessVariables;
import app.epistola.valtimo.web.rest.dto.BpmnValidationReport;
import app.epistola.valtimo.web.rest.dto.CatalogRedeployResult;
import app.epistola.valtimo.web.rest.dto.ChangelogRelease;
import app.epistola.valtimo.web.rest.dto.ClasspathCatalog;
import app.epistola.valtimo.web.rest.dto.ConnectionStatus;
import app.epistola.valtimo.web.rest.dto.ContractCompatibilitySeverity;
import app.epistola.valtimo.web.rest.dto.PendingJob;
import app.epistola.valtimo.web.rest.dto.PluginUsageEntry;
import app.epistola.valtimo.web.rest.dto.ProcessLinkExport;
import app.epistola.valtimo.web.rest.dto.ReconcileResult;
import app.epistola.valtimo.web.rest.dto.VersionInfo;
import com.ritense.plugin.domain.PluginConfiguration;
import com.ritense.plugin.domain.PluginConfigurationId;
import com.ritense.plugin.domain.PluginProcessLink;
import com.ritense.plugin.service.PluginService;
import com.ritense.processdocument.domain.ProcessDefinitionCaseDefinition;
import com.ritense.processdocument.domain.ProcessDefinitionId;
import com.ritense.processdocument.service.ProcessDefinitionCaseDefinitionService;
import com.ritense.processlink.service.ProcessLinkService;
import com.ritense.valtimo.contract.case_.CaseDefinitionId;
import com.ritense.valtimo.epistola.plugin.EpistolaPlugin;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import app.epistola.valtimo.logging.Failures;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.Execution;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.FlowElement;
import org.operaton.bpm.model.bpmn.instance.FlowNode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Service providing administrative information about the Epistola plugin:
 * connection health, version info, and usage overview across process definitions.
 */
@Slf4j
@RequiredArgsConstructor
public class EpistolaAdminService {

    private static final Set<String> EPISTOLA_ACTION_KEYS = java.util.stream.Stream.concat(
            app.epistola.valtimo.domain.EpistolaProcessVariables.GENERATING_ACTION_KEYS.stream(),
            Set.of("epistola-check-job-status", "epistola-download-document").stream()
    ).collect(java.util.stream.Collectors.toUnmodifiableSet());

    /** Catalog import type — mirrors the value used by the startup sync trigger. */
    private static final String CONTRACT_VERSION_RESOURCE = "epistola-contract-version.txt";
    private static final Pattern SEMVER_PREFIX = Pattern.compile("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?(-[^+]*)?.*");

    private final PluginService pluginService;
    private final EpistolaService epistolaService;
    private final EpistolaMessageCorrelationService correlationService;
    private final ProcessLinkService processLinkService;
    private final RepositoryService repositoryService;
    private final RuntimeService runtimeService;
    private final ProcessDefinitionCaseDefinitionService processDefinitionCaseDefinitionService;
    private final EpistolaProcessDefinitionValidator processDefinitionValidator;
    private final EpistolaCatalogSyncService catalogSyncService;
    private final VersionCheckService versionCheckService;

    /**
     * Latest BPMN race-safety validation report: the violation snapshot (empty when
     * everything's well-formed — the desired steady state) plus the last-checked
     * timestamp and scan cadence so the admin UI can convey freshness. Cheap to call —
     * backed by an in-memory snapshot the validator updates on its scheduled tick.
     */
    public BpmnValidationReport getValidationReport() {
        return new BpmnValidationReport(
                processDefinitionValidator.getLastCheckedAt(),
                processDefinitionValidator.getRefreshIntervalMs(),
                processDefinitionValidator.getViolations()
        );
    }

    /**
     * Check connectivity to Epistola for each plugin configuration.
     * Uses getCatalogs() as a lightweight health probe.
     */
    public List<ConnectionStatus> checkConnections() {
        List<ConnectionStatus> results = new ArrayList<>();

        for (var entry : loadPluginConfigurations()) {
            PluginConfiguration config = entry.config();
            EpistolaPlugin plugin = entry.plugin();

            long start = System.currentTimeMillis();
            try {
                epistolaService.getCatalogs(plugin.getBaseUrl(), plugin.getApiKey(), plugin.getTenantId(), null);
                EpistolaService.SystemInfo systemInfo = fetchSystemInfo(plugin);
                String contractVersion = getContractVersion();
                ContractCompatibilitySeverity compatibilitySeverity = classifyContractCompatibility(
                        contractVersion,
                        systemInfo != null ? systemInfo.contractVersion() : null
                );
                long latency = System.currentTimeMillis() - start;
                results.add(new ConnectionStatus(
                        config.getId().toString(),
                        config.getTitle(),
                        plugin.getTenantId(),
                        true,
                        latency,
                        null,
                        systemInfo != null ? systemInfo.serverVersion() : null,
                        contractVersion,
                        systemInfo != null ? systemInfo.contractVersion() : null,
                        compatibilitySeverity
                ));
            } catch (Exception e) {
                long latency = System.currentTimeMillis() - start;
                log.debug("Connection check failed for configuration '{}': {}", config.getTitle(), e.getMessage());
                results.add(new ConnectionStatus(
                        config.getId().toString(),
                        config.getTitle(),
                        plugin.getTenantId(),
                        false,
                        latency,
                        e.getMessage(),
                        null,
                        getContractVersion(),
                        null,
                        ContractCompatibilitySeverity.UNKNOWN
                ));
            }
        }

        return results;
    }

    /**
     * Get version information for the plugin (and Epistola server if reachable).
     */
    public VersionInfo getVersions() {
        String pluginVersion = getPluginVersion();
        return new VersionInfo(pluginVersion, versionCheckService.status(pluginVersion));
    }

    private EpistolaService.SystemInfo fetchSystemInfo(EpistolaPlugin plugin) {
        try {
            return epistolaService.getSystemInfo(plugin.getBaseUrl(), plugin.getApiKey());
        } catch (Exception e) {
            log.debug("Could not fetch Epistola system metadata for tenant {}: {}",
                    plugin.getTenantId(), e.getMessage());
            return null;
        }
    }

    /**
     * How the plugin's contract and the server's go together: another major is an error (since
     * contract 2.0 the media type carries the major, so the server refuses every request), a server
     * a minor behind a warning. A pre-release on either side is a warning unless both are exactly
     * the same: alpha releases change in place, so 2.0.0-alpha.2 and 2.0.0-alpha.3 may disagree.
     */
    static ContractCompatibilitySeverity classifyContractCompatibility(
            String contractVersion,
            String serverContractVersion
    ) {
        Optional<SemanticVersion> local = SemanticVersion.parse(contractVersion);
        Optional<SemanticVersion> server = SemanticVersion.parse(serverContractVersion);
        if (local.isEmpty() || server.isEmpty()) {
            return ContractCompatibilitySeverity.UNKNOWN;
        }
        if (local.get().major() != server.get().major()) {
            return ContractCompatibilitySeverity.ERROR;
        }
        if (server.get().minor() < local.get().minor()) {
            return ContractCompatibilitySeverity.WARNING;
        }
        if ((local.get().preRelease() || server.get().preRelease())
                && !contractVersion.trim().equals(serverContractVersion.trim())) {
            return ContractCompatibilitySeverity.WARNING;
        }
        return ContractCompatibilitySeverity.OK;
    }

    /**
     * The plugin's CHANGELOG, parsed into structured releases for the admin UI.
     * The raw markdown is bundled into the jar at build time (classpath
     * {@code epistola/CHANGELOG.md}). Returns an empty list rather than failing
     * if it is absent or unparseable — the admin page treats it as non-critical.
     */
    public List<ChangelogRelease> getChangelog() {
        return ChangelogParser.parse(readBundledChangelog());
    }

    private String readBundledChangelog() {
        try (var in = getClass().getClassLoader().getResourceAsStream("epistola/CHANGELOG.md")) {
            if (in == null) {
                log.debug("epistola/CHANGELOG.md not found on classpath");
                return null;
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("Failed to read bundled CHANGELOG: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Scan all deployed process definitions for Epistola process links.
     * Reports each usage with basic problem detection.
     */
    public List<PluginUsageEntry> getPluginUsage() {
        List<PluginUsageEntry> entries = new ArrayList<>();
        EpistolaReferenceCache refCache = new EpistolaReferenceCache();

        List<ProcessDefinition> processDefinitions = repositoryService.createProcessDefinitionQuery()
                .latestVersion()
                .list();

        for (ProcessDefinition processDef : processDefinitions) {
            List<PluginProcessLink> epistolaLinks = processLinkService.getProcessLinks(processDef.getId()).stream()
                    .filter(PluginProcessLink.class::isInstance)
                    .map(PluginProcessLink.class::cast)
                    .filter(link -> EPISTOLA_ACTION_KEYS.contains(link.getPluginActionDefinitionKey()))
                    .toList();

            if (epistolaLinks.isEmpty()) {
                continue;
            }

            // Resolve case definition for this process
            var caseInfo = resolveCaseDefinition(processDef.getId());

            for (PluginProcessLink link : epistolaLinks) {
                String activityName = resolveActivityName(processDef.getId(), link.getActivityId());
                String configTitle = resolveConfigurationTitle(link.getPluginConfigurationId());
                List<String> problems = detectProblems(link, refCache);
                List<String> notes = new ArrayList<>();
                if (app.epistola.valtimo.domain.EpistolaProcessVariables.GENERATING_ACTION_KEYS
                                .contains(link.getPluginActionDefinitionKey())
                        && !runsAsynchronously(processDef.getId(), link.getActivityId())) {
                    notes.add(NO_ASYNC_BOUNDARY);
                }

                entries.add(new PluginUsageEntry(
                        link.getId().toString(),
                        caseInfo != null ? caseInfo.key() : null,
                        caseInfo != null ? caseInfo.versionTag() : null,
                        processDef.getKey(),
                        processDef.getName() != null ? processDef.getName() : processDef.getKey(),
                        link.getActivityId(),
                        activityName,
                        link.getPluginActionDefinitionKey(),
                        link.getPluginConfigurationId().toString(),
                        configTitle,
                        problems,
                        notes
                ));
            }
        }

        return entries;
    }

    /**
     * Export a single process link in Valtimo's .process-link.json auto-deploy format.
     */
    public ProcessLinkExport exportProcessLink(UUID processLinkId) {
        PluginProcessLink link = processLinkService.getProcessLink(processLinkId, PluginProcessLink.class);
        if (!EPISTOLA_ACTION_KEYS.contains(link.getPluginActionDefinitionKey())) {
            throw new IllegalArgumentException(
                    "Process link " + processLinkId + " is not an Epistola action");
        }
        return new ProcessLinkExport(
                link.getActivityId(),
                link.getActivityType().getValue(),
                link.getProcessLinkType(),
                link.getPluginConfigurationId() != null ? link.getPluginConfigurationId().toString() : null,
                link.getPluginActionDefinitionKey(),
                link.getActionProperties()
        );
    }

    /**
     * Find all process instances currently waiting for an Epistola document generation result.
     */
    public List<PendingJob> getPendingJobs() {
        List<Execution> waitingExecutions = runtimeService.createExecutionQuery()
                .messageEventSubscriptionName(EpistolaProcessVariables.MESSAGE_NAME)
                .list();

        if (waitingExecutions.isEmpty()) {
            return List.of();
        }

        Map<String, String> configTitlesByTenant = buildTenantConfigTitleMap();
        List<PendingJob> jobs = new ArrayList<>();

        for (Execution execution : waitingExecutions) {
            try {
                String jobPath = (String) runtimeService.getVariable(
                        execution.getId(), EpistolaProcessVariables.WAIT_FOR);

                String tenantId;
                String requestId;
                String status;
                if (jobPath != null) {
                    String[] parts = EpistolaMessageCorrelationService.parseJobPath(jobPath);
                    tenantId = parts[0];
                    requestId = parts[1];
                    status = PendingJob.STATUS_WAITING;
                } else {
                    // No correlation token pinned: the collector can never wake this execution, so the
                    // process is stuck (e.g. an ambiguous merged catch event, or auto-wiring disabled).
                    // Previously these were skipped and thus invisible in admin — exactly the casualty an
                    // operator most needs to see. Surface it as UNWIRED. tenantId is best-effort from the
                    // standalone epistolaTenantId variable generate-document writes at instance scope
                    // (present even without the token), so the row still lands on the right config card.
                    Object tenant = runtimeService.getVariable(
                            execution.getId(), EpistolaProcessVariables.TENANT_ID);
                    tenantId = tenant instanceof String s ? s : null;
                    requestId = null;
                    status = PendingJob.STATUS_UNWIRED;
                }

                // Resolve activity ID from active activities on this execution
                List<String> activeActivities = runtimeService.getActiveActivityIds(execution.getId());
                String activityId = activeActivities.isEmpty() ? null : activeActivities.get(0);

                // Resolve process definition from process instance
                String processDefinitionKey = execution.getProcessDefinitionKey();
                ProcessDefinition processDef = resolveProcessDefinition(processDefinitionKey);
                String processDefName = processDef != null
                        ? (processDef.getName() != null ? processDef.getName() : processDef.getKey())
                        : processDefinitionKey;
                String activityName = activityId != null && processDef != null
                        ? resolveActivityName(processDef.getId(), activityId)
                        : activityId;

                String configTitle = tenantId != null
                        ? configTitlesByTenant.getOrDefault(tenantId, tenantId)
                        : null;

                jobs.add(new PendingJob(
                        execution.getId(),
                        execution.getProcessInstanceId(),
                        processDefinitionKey,
                        processDefName,
                        activityId,
                        activityName,
                        tenantId,
                        requestId,
                        configTitle,
                        status
                ));
            } catch (Exception e) {
                log.warn("Failed to read pending job for execution {}: {}",
                        execution.getId(), e.getMessage());
            }
        }

        return jobs;
    }

    /**
     * Manual recovery for a stuck Epistola catch event.
     *
     * <p>Looks up the execution by id, validates that it still has an active
     * {@code EpistolaDocumentGenerated} subscription, reads its {@code epistolaWaitFor} jobPath,
     * fetches the current job status from Epistola, and runs message correlation
     * if the job is in a terminal state. This is the way out when the natural
     * collector→correlate path missed the original message — typically a narrow
     * transactional race between the result-collector poll and the BPMN engine
     * commit; see {@link app.epistola.valtimo.deployment.EpistolaProcessDefinitionValidator}
     * for the structural prevention.
     *
     * @param executionId the catch-event execution id (matches the {@code executionId}
     *                    field of the {@link PendingJob} rows shown in the admin UI).
     * @throws IllegalArgumentException if the execution doesn't exist, isn't waiting
     *         for an Epistola message, has no jobPath variable, or no plugin configuration
     *         is registered for its tenant.
     * @return a {@link ReconcileResult}; {@link ReconcileResult#correlated()} is
     *         {@code false} when nothing was delivered, and {@link ReconcileResult#outcome()} says
     *         why: the job is still running, the wait is pinned to something Epistola cannot answer
     *         for (no retry can wake it — the process must go back to its generate step), or
     *         Epistola could not be reached.
     */
    public ReconcileResult reconcile(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId must not be blank");
        }

        Execution execution = runtimeService.createExecutionQuery()
                .executionId(executionId)
                .messageEventSubscriptionName(EpistolaProcessVariables.MESSAGE_NAME)
                .singleResult();
        if (execution == null) {
            throw new IllegalArgumentException(
                    "Execution " + executionId + " not found or not waiting for an Epistola message");
        }

        String jobPath = (String) runtimeService.getVariable(
                execution.getId(), EpistolaProcessVariables.WAIT_FOR);
        if (jobPath == null) {
            // Execution exists and has the subscription but lost the variable somehow;
            // we can't reconstruct (tenantId, requestId) without it.
            throw new IllegalArgumentException(
                    "Execution " + executionId + " has no " + EpistolaProcessVariables.WAIT_FOR + " variable, "
                            + "so no result can wake it. Move the process back to its generate-document step "
                            + "to start a new generation.");
        }

        String[] parts = EpistolaMessageCorrelationService.parseJobPath(jobPath);
        String tenantId = parts[0];
        String requestId = parts[1];

        if (!isJobId(requestId)) {
            // Development builds just before 1.0.0 (#221) pinned "refused-<uuid>" for a generation
            // Epistola refused, and an author can set epistolaWaitFor by hand. Neither is a job Epistola
            // can answer for (the client refuses to send it), so asking would only fail; the way out
            // is a new generation.
            log.info("Reconcile: execution {} waits on '{}', which is not an Epistola job id — "
                    + "the process must go back to its generate step", execution.getId(), requestId);
            return unresolved(execution, tenantId, requestId, ReconcileResult.Outcome.NOT_A_JOB);
        }

        EpistolaPlugin plugin = findPluginForTenant(tenantId);
        GenerationJobDetail detail;
        try {
            detail = epistolaService.getJobStatus(plugin.getBaseUrl(), plugin.getApiKey(), tenantId, requestId);
        } catch (EpistolaApiException e) {
            // A 404/410 is Epistola saying it does not know this job — typically a process moved back
            // to its catch event, waiting on a job that is gone. Retrying cannot change that answer.
            // Any other failure (a refused API key, a 5xx, no connection) is about the connection,
            // not the job, so it must not send the operator back to the generate step.
            ReconcileResult.Outcome outcome = isJobGone(e)
                    ? ReconcileResult.Outcome.UNKNOWN_TO_EPISTOLA
                    : ReconcileResult.Outcome.EPISTOLA_ERROR;
            log.warn("Reconcile: could not read job tenantId={}, requestId={} for execution {} (HTTP {}, {}): {}",
                    tenantId, requestId, execution.getId(), e.getHttpStatus(), Failures.describe(e), outcome);
            return unresolved(execution, tenantId, requestId, outcome);
        }
        GenerationJobStatus status = detail.getStatus();

        if (!isTerminal(status)) {
            log.info("Reconcile: tenantId={}, requestId={} still {} on Epistola — nothing to correlate",
                    tenantId, requestId, status);
            return new ReconcileResult(
                    execution.getId(),
                    execution.getProcessInstanceId(),
                    tenantId,
                    requestId,
                    status.name(),
                    null,
                    false,
                    ReconcileResult.Outcome.STILL_RUNNING
            );
        }

        int count = correlationService.correlateCompletion(
                tenantId,
                requestId,
                status.name(),
                detail.getDocumentId(),
                detail.getErrorMessage()
        );
        log.info("Reconcile: correlated executionId={} (tenantId={}, requestId={}, status={}): {} instance(s)",
                execution.getId(), tenantId, requestId, status, count);

        return new ReconcileResult(
                execution.getId(),
                execution.getProcessInstanceId(),
                tenantId,
                requestId,
                status.name(),
                count,
                true,
                ReconcileResult.Outcome.CORRELATED
        );
    }

    private static ReconcileResult unresolved(Execution execution, String tenantId, String requestId,
                                              ReconcileResult.Outcome outcome) {
        return new ReconcileResult(
                execution.getId(),
                execution.getProcessInstanceId(),
                tenantId,
                requestId,
                null,
                null,
                false,
                outcome
        );
    }

    private static boolean isJobGone(EpistolaApiException e) {
        Integer status = e.getHttpStatus();
        return status != null && (status == 404 || status == 410);
    }

    /** Epistola's generation job ids are UUIDs; anything else is not a job it can answer for. */
    private static boolean isJobId(String requestId) {
        try {
            UUID.fromString(requestId);
            // UUID.fromString accepts shortened groups ("1-2-3-4-5"); a job id is the canonical form.
            return requestId.length() == 36;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isTerminal(GenerationJobStatus status) {
        return status == GenerationJobStatus.COMPLETED
                || status == GenerationJobStatus.FAILED
                || status == GenerationJobStatus.CANCELLED;
    }

    private EpistolaPlugin findPluginForTenant(String tenantId) {
        for (PluginConfigEntry entry : loadPluginConfigurations()) {
            if (tenantId.equals(entry.plugin().getTenantId())) {
                return entry.plugin();
            }
        }
        throw new IllegalArgumentException(
                "No Epistola plugin configuration found for tenantId=" + tenantId);
    }

    private PluginConfigEntry findConfigEntry(String configurationId) {
        for (PluginConfigEntry entry : loadPluginConfigurations()) {
            if (entry.config().getId().toString().equals(configurationId)) {
                return entry;
            }
        }
        throw new IllegalArgumentException(
                "No Epistola plugin configuration found with id=" + configurationId);
    }

    /**
     * List the classpath catalogs available to manually (re)deploy for a plugin
     * configuration, each annotated with whether it currently exists in that
     * configuration's Epistola installation. Existence is resolved live by querying
     * Epistola (it exposes no catalog version, so this is presence, not a version
     * match). If Epistola is unreachable the status is {@code UNKNOWN} — never
     * falsely reported as missing.
     */
    public List<ClasspathCatalog> listClasspathCatalogs(String configurationId) {
        EpistolaPlugin plugin = findConfigEntry(configurationId).plugin();
        Optional<List<CatalogInfo>> epistolaCatalogs = fetchEpistolaCatalogs(plugin);

        return catalogSyncService.listClasspathCatalogs().stream()
                .map(c -> new ClasspathCatalog(
                        c.slug(),
                        c.version(),
                        epistolaCatalogs
                                .map(catalogs -> !catalogsNamed(catalogs, catalogSyncService.importedAs(c, plugin.getTenantId()).toString(),
                                        plugin.getTenantId()).isEmpty()
                                        ? ClasspathCatalog.IN_EPISTOLA
                                        : ClasspathCatalog.NOT_IN_EPISTOLA)
                                .orElse(ClasspathCatalog.UNKNOWN)))
                .toList();
    }

    /**
     * The catalogs among {@code catalogs} a stored catalog reference names, as generation picks them
     * ({@link CatalogRef#select}): more than one means it is ambiguous.
     */
    private static List<CatalogInfo> catalogsNamed(List<CatalogInfo> catalogs, String catalogId, String tenantId) {
        CatalogRef ref;
        try {
            ref = CatalogRef.parse(catalogId);
        } catch (IllegalArgumentException e) {
            return List.of();
        }
        return ref.select(catalogs, c -> new CatalogRef(c.registry(), c.namespace(), c.key()), tenantId);
    }

    private Optional<List<CatalogInfo>> fetchEpistolaCatalogs(EpistolaPlugin plugin) {
        try {
            return Optional.of(epistolaService
                    .getCatalogs(plugin.getBaseUrl(), plugin.getApiKey(), plugin.getTenantId(), null));
        } catch (Exception e) {
            log.debug("Could not list Epistola catalogs for existence check: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Force-redeploy a single classpath catalog to the configuration's Epistola
     * installation. Explicit operator action — runs regardless of the
     * {@code templateSyncEnabled} plugin property (which only gates the automatic
     * startup sync) and regardless of whether the catalog version changed.
     */
    public CatalogRedeployResult redeployCatalog(String configurationId, String slug) {
        EpistolaPlugin plugin = findConfigEntry(configurationId).plugin();
        EpistolaCatalogSyncService.RedeployOutcome outcome = catalogSyncService.redeployCatalog(
                configurationId,
                plugin.getBaseUrl(),
                plugin.getApiKey(),
                plugin.getTenantId(),
                slug);
        return new CatalogRedeployResult(
                outcome.slug(),
                outcome.version(),
                outcome.success(),
                outcome.catalogId(),
                outcome.newlyInstalled(),
                outcome.total(),
                outcome.errorMessage(),
                outcome.httpStatus());
    }

    private Map<String, String> buildTenantConfigTitleMap() {
        Map<String, String> result = new HashMap<>();
        for (PluginConfigEntry entry : loadPluginConfigurations()) {
            result.put(entry.plugin().getTenantId(), entry.config().getTitle());
        }
        return result;
    }

    private record CaseInfo(String key, String versionTag) {}

    private CaseInfo resolveCaseDefinition(String processDefinitionId) {
        try {
            ProcessDefinitionCaseDefinition link = processDefinitionCaseDefinitionService
                    .findByProcessDefinitionId(ProcessDefinitionId.of(processDefinitionId));
            if (link != null) {
                var caseDefId = link.getId().getCaseDefinitionId();
                return new CaseInfo(caseDefId.getKey(), versionTagOf(caseDefId));
            }
        } catch (Exception e) {
            log.debug("Could not resolve case definition for process '{}': {}", processDefinitionId, e.getMessage());
        }
        return null;
    }

    /**
     * A case definition's version, read from its {@code key:version} string form (the form
     * {@code CaseDefinitionId.of(String)} parses) rather than {@code getVersionTag()}. That accessor
     * returns Valtimo's {@code org.semver4j.Semver}, and the plugin shades semver4j: relocation
     * rewrites the call to return the plugin's copy, a method Valtimo does not have, so it fails
     * with {@code NoSuchMethodError} in every host. Never name a semver4j type in a call into
     * Valtimo; {@code ShadedJarHostBoundaryTest} guards it.
     */
    static String versionTagOf(CaseDefinitionId caseDefinitionId) {
        String id = caseDefinitionId.toString();
        String prefix = caseDefinitionId.getKey() + ":";
        if (id == null || !id.startsWith(prefix) || id.length() == prefix.length()) {
            return null;
        }
        return id.substring(prefix.length());
    }

    private ProcessDefinition resolveProcessDefinition(String processDefinitionKey) {
        try {
            return repositoryService.createProcessDefinitionQuery()
                    .processDefinitionKey(processDefinitionKey)
                    .latestVersion()
                    .singleResult();
        } catch (Exception e) {
            log.debug("Could not resolve process definition for key '{}': {}", processDefinitionKey, e.getMessage());
        }
        return null;
    }

    /**
     * A generate step that Epistola refuses raises an incident only when it runs in a job of its own:
     * without one the refusal goes back to whoever started the step (a task completed, a case started),
     * whose submit rolls back, and no incident is raised (ADR 0009, third addendum). That can be a
     * deliberate choice, so it is a note, not a problem.
     */
    static final String NO_ASYNC_BOUNDARY = "No async boundary (asyncBefore): if the generation cannot start, "
            + "the person completing the previous step sees a generic error and their submit is rolled back, "
            + "instead of an incident being raised. Fine if intended; otherwise mark the activity "
            + "'Asynchronous before'.";

    /** Whether the activity starts a job of its own (asyncBefore); true when it cannot be told. */
    boolean runsAsynchronously(String processDefinitionId, String activityId) {
        try {
            BpmnModelInstance model = repositoryService.getBpmnModelInstance(processDefinitionId);
            if (model != null && model.getModelElementById(activityId) instanceof FlowNode node) {
                return node.isOperatonAsyncBefore();
            }
        } catch (Exception e) {
            log.debug("Could not read the async boundary of '{}': {}", activityId, Failures.describe(e));
        }
        return true;
    }

    private String resolveActivityName(String processDefinitionId, String activityId) {
        try {
            BpmnModelInstance model = repositoryService.getBpmnModelInstance(processDefinitionId);
            if (model != null) {
                FlowElement element = model.getModelElementById(activityId);
                if (element != null && element.getName() != null) {
                    return element.getName();
                }
            }
        } catch (Exception e) {
            log.debug("Could not resolve activity name for '{}': {}", activityId, e.getMessage());
        }
        return activityId;
    }

    private String resolveConfigurationTitle(PluginConfigurationId configurationId) {
        try {
            List<?> configurations = pluginService.findPluginConfigurations(
                    EpistolaPlugin.class, props -> true);
            for (Object config : configurations) {
                PluginConfiguration pluginConfig = (PluginConfiguration) config;
                if (pluginConfig.getId().equals(configurationId)) {
                    return pluginConfig.getTitle();
                }
            }
        } catch (Exception e) {
            log.debug("Could not resolve configuration title for '{}': {}", configurationId, e.getMessage());
        }
        return configurationId.toString();
    }

    @SuppressWarnings("removal")
    private List<String> detectProblems(PluginProcessLink link, EpistolaReferenceCache refCache) {
        List<String> problems = new ArrayList<>();

        GenerateDocumentActionConfiguration actionConfig = null;
        if ("epistola-generate-document".equals(link.getPluginActionDefinitionKey())) {
            try {
                actionConfig = GenerateDocumentActionConfigurationRegistry.parse(link.getActionProperties());
                if (actionConfig.version() < GenerateDocumentActionConfigurationRegistry.LATEST_VERSION) {
                    problems.add("Generate-document action configuration v" + actionConfig.version()
                            + " is outdated; open and save this action to upgrade to v"
                            + GenerateDocumentActionConfigurationRegistry.LATEST_VERSION);
                }
            } catch (IllegalArgumentException exception) {
                problems.add(exception.getMessage());
                return problems;
            }
        }

        EpistolaPlugin plugin;
        try {
            plugin = (EpistolaPlugin) pluginService.createInstance(link.getPluginConfigurationId());
        } catch (Exception e) {
            problems.add("Plugin configuration not found or invalid: " + e.getMessage());
            return problems;
        }

        if (actionConfig != null) {
            String catalogId = actionConfig.catalogId();
            String templateId = actionConfig.templateId();
            String variantId = actionConfig.variantId() instanceof LiteralScalar literal
                    ? literal.source()
                    : null;

            boolean catalogConfigured = catalogId != null && !catalogId.isBlank();
            boolean templateConfigured = templateId != null && !templateId.isBlank();

            if (!templateConfigured) {
                problems.add("No template configured");
            }
            if (!catalogConfigured) {
                problems.add("No catalog configured");
            }

            // Best-effort: verify the configured references still exist in the connected
            // Epistola installation (e.g. a classpath catalog whose startup auto-deploy
            // failed). Ordered catalog -> template -> variant, each gated on the previous
            // existing so a missing catalog doesn't also report a misleading "template not
            // found". When Epistola is unreachable the cache yields an empty Optional and
            // the checks are skipped — never a false "does not exist" (reachability is the
            // /health tab's job). variantId is only checked when it is a plain literal;
            // a JSONata expression resolves at runtime and cannot be verified statically.
            if (catalogConfigured && templateConfigured) {
                String configId = link.getPluginConfigurationId().toString();
                // The environment the link generates in, as generation picks it; null when it is
                // an expression only known at run time, and then every catalog of the tenant counts.
                String environmentId = environmentOf(actionConfig, plugin);
                String where = environmentId == null ? "in Epistola" : "in environment '" + environmentId + "'";

                Optional<List<CatalogInfo>> catalogs = refCache.catalogs(configId, environmentId, plugin);
                if (catalogs.isEmpty() && environmentId != null && refCache.isMissingEnvironment(configId, environmentId)) {
                    problems.add("Environment '" + environmentId + "' does not exist in Epistola");
                } else if (catalogs.isPresent()) {
                    List<CatalogInfo> matching = catalogsNamed(catalogs.get(), catalogId, plugin.getTenantId());
                    if (matching.isEmpty()) {
                        problems.add(environmentId == null
                                ? "Catalog '" + catalogId + "' does not exist in Epistola"
                                : "Catalog '" + catalogId + "' is not deployed to environment '" + environmentId + "'");
                    } else if (matching.size() > 1) {
                        problems.add("Catalog '" + catalogId + "' is ambiguous " + where + ": "
                                + "it names catalogs in several namespaces; select it again to name it in full");
                    } else {
                        if (!CatalogRef.parse(catalogId).isQualified()) {
                            problems.add("Catalog '" + catalogId + "' is not named in full; it resolves to '"
                                    + matching.get(0).id() + "'. Select the catalog again in this action to store its full name");
                        }
                        // With no release to read, a template check would only mislead.
                        // A range only known at run time cannot be checked: the highest release is.
                        String versionRange = actionConfig.literalVersionRange().orElse(null);
                        if (rangeSatisfied(refCache, configId, catalogId, environmentId,
                                versionRange, plugin, problems)) {
                            Optional<Set<String>> templateIds =
                                    refCache.templateIds(configId, catalogId, environmentId, versionRange, plugin);
                            if (templateIds.isPresent()) {
                                if (!templateIds.get().contains(templateId)) {
                                    problems.add("Template '" + templateId
                                            + "' does not exist in catalog '" + catalogId + "'"
                                                    + (environmentId == null ? "" : " as deployed to environment '" + environmentId + "'")
                                            + (versionRange == null ? "" : " in the release '" + versionRange + "' selects"));
                                } else if (variantId != null && !variantId.isBlank()) {
                                    Optional<Set<String>> variantIds =
                                            refCache.variantIds(configId, catalogId, templateId, environmentId, versionRange, plugin);
                                    if (variantIds.isPresent() && !variantIds.get().contains(variantId)) {
                                        problems.add("Variant '" + variantId
                                                + "' does not exist for template '" + templateId + "'");
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return problems;
    }

    /**
     * Whether the link's version range selects a release, adding a problem when it does not. True
     * without a range, and when the releases cannot be read (the check is then skipped, as every
     * existence check here is).
     */
    private static boolean rangeSatisfied(
            EpistolaReferenceCache refCache, String configId, String catalogId, String environmentId,
            String versionRange, EpistolaPlugin plugin, List<String> problems) {
        if (versionRange == null) {
            return true;
        }
        Optional<CatalogReleases> releases =
                refCache.releases(configId, catalogId, environmentId, versionRange, plugin);
        if (releases.isEmpty() || releases.get().selected() != null) {
            return true;
        }
        problems.add("No release of catalog '" + catalogId + "'"
                + (environmentId == null ? "" : " deployed to environment '" + environmentId + "'")
                + " satisfies version range '" + versionRange + "'");
        return false;
    }

    /**
     * Per-{@link #getPluginUsage()}-invocation memo of which catalog/template/variant
     * ids exist in the connected Epistola installation. Created fresh per call so an
     * admin refresh sees current state. A failed fetch is memoized as
     * {@link Optional#empty()} so an unreachable config is not re-probed for every
     * link (a plain nullable Set would not stick — {@code computeIfAbsent} does not
     * store {@code null}). Non-static so it closes over {@code epistolaService}/{@code log}.
     */
    private final class EpistolaReferenceCache {

        private final Map<String, Optional<List<CatalogInfo>>> catalogsByConfig = new HashMap<>();
        private final Set<String> missingEnvironments = new HashSet<>();
        private final Map<String, Optional<Set<String>>> templateIdsByConfigCatalog = new HashMap<>();
        private final Map<String, Optional<Set<String>>> variantIdsByConfigCatalogTemplate = new HashMap<>();
        private final Map<String, Optional<CatalogReleases>> releasesByConfigCatalog = new HashMap<>();

        Optional<CatalogReleases> releases(
                String configId, String catalogId, String environmentId, String versionRange, EpistolaPlugin plugin) {
            return releasesByConfigCatalog.computeIfAbsent(
                    configId + '|' + catalogId + '|' + environmentId + '|' + versionRange, k -> {
                        try {
                            return Optional.of(epistolaService.getReleases(plugin.getBaseUrl(), plugin.getApiKey(),
                                    plugin.getTenantId(), catalogId, environmentId, versionRange));
                        } catch (Exception e) {
                            log.debug("Release check skipped for config {} catalog {}: {}",
                                    configId, catalogId, e.getMessage());
                            return Optional.empty();
                        }
                    });
        }

        /**
         * Present = the catalogs a link may name (those deployed to {@code environmentId}, or all
         * of them when it is null); empty = lookup failed (caller must skip the check).
         */
        Optional<List<CatalogInfo>> catalogs(String configId, String environmentId, EpistolaPlugin plugin) {
            return catalogsByConfig.computeIfAbsent(configId + '|' + environmentId, k -> {
                try {
                    return Optional.of(epistolaService.getCatalogs(
                            plugin.getBaseUrl(), plugin.getApiKey(), plugin.getTenantId(), environmentId));
                } catch (EpistolaApiException e) {
                    if (environmentId != null && Integer.valueOf(404).equals(e.getHttpStatus())) {
                        missingEnvironments.add(k);
                    }
                    log.debug("Catalog existence check skipped for config {}: {}", configId, e.getMessage());
                    return Optional.empty();
                } catch (Exception e) {
                    log.debug("Catalog existence check skipped for config {}: {}",
                            configId, e.getMessage());
                    return Optional.empty();
                }
            });
        }

        /** True when looking up {@code environmentId}'s catalogs found no such environment. */
        boolean isMissingEnvironment(String configId, String environmentId) {
            return missingEnvironments.contains(configId + '|' + environmentId);
        }

        Optional<Set<String>> templateIds(
                String configId, String catalogId, String environmentId, String versionRange, EpistolaPlugin plugin) {
            return templateIdsByConfigCatalog.computeIfAbsent(
                    configId + '|' + catalogId + '|' + environmentId + '|' + versionRange, k -> {
                try {
                    return Optional.of(epistolaService
                            .getTemplates(plugin.getBaseUrl(), plugin.getApiKey(),
                                    plugin.getTenantId(), catalogId, environmentId, versionRange)
                            .stream().map(TemplateInfo::id).collect(Collectors.toSet()));
                } catch (Exception e) {
                    log.debug("Template existence check skipped for config {} catalog {}: {}",
                            configId, catalogId, e.getMessage());
                    return Optional.empty();
                }
            });
        }

        Optional<Set<String>> variantIds(String configId, String catalogId,
                                          String templateId, String environmentId, String versionRange,
                                          EpistolaPlugin plugin) {
            return variantIdsByConfigCatalogTemplate.computeIfAbsent(
                    configId + '|' + catalogId + '|' + templateId + '|' + environmentId + '|' + versionRange, k -> {
                        try {
                            return Optional.of(epistolaService
                                    .getVariants(plugin.getBaseUrl(), plugin.getApiKey(),
                                            plugin.getTenantId(), catalogId, templateId, environmentId, versionRange)
                                    .stream().map(VariantInfo::id).collect(Collectors.toSet()));
                        } catch (Exception e) {
                            log.debug("Variant existence check skipped for config {} "
                                    + "catalog {} template {}: {}",
                                    configId, catalogId, templateId, e.getMessage());
                            return Optional.empty();
                        }
                    });
        }
    }

    /**
     * The environment a generate-document link renders in, as {@code EpistolaPlugin} picks it: the
     * action's own, else the configuration's default. Null when the action names it with an
     * expression evaluated at run time — no single environment applies then — or when neither is set.
     */
    @SuppressWarnings("removal")
    static String environmentOf(GenerateDocumentActionConfiguration actionConfig, EpistolaPlugin plugin) {
        var configured = actionConfig.environmentId();
        if (configured != null && configured.isConfigured()) {
            if (configured instanceof LiteralScalar literal) {
                return literal.source().trim();
            }
            Matcher literal = ENVIRONMENT_LITERAL.matcher(configured.source());
            return literal.matches() ? literal.group(2) : null;
        }
        String fallback = plugin.getDefaultEnvironmentId();
        return fallback == null || fallback.isBlank() ? null : fallback;
    }

    /** A JSONata string literal holding an environment key, which can be read without evaluating. */
    private static final Pattern ENVIRONMENT_LITERAL = Pattern.compile("^\\s*([\"'])([a-z0-9][a-z0-9-]*)\\1\\s*$");

    private String getPluginVersion() {
        // Implementation-Version is set on the jar manifest by the build (see
        // backend/plugin/build.gradle.kts). It is only meaningful for versioned
        // (release) builds; plain local builds leave Gradle's "unspecified"
        // default, which we surface as "development".
        String version = EpistolaAdminService.class.getPackage().getImplementationVersion();
        if (version == null || version.isBlank() || "unspecified".equals(version)) {
            return "development";
        }
        return version;
    }

    private String getContractVersion() {
        try (var in = getClass().getClassLoader().getResourceAsStream(CONTRACT_VERSION_RESOURCE)) {
            if (in == null) {
                return null;
            }
            String version = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
            return version.isBlank() ? null : version;
        } catch (Exception e) {
            log.debug("Failed to read {}: {}", CONTRACT_VERSION_RESOURCE, e.getMessage());
            return null;
        }
    }

    private record SemanticVersion(int major, int minor, boolean preRelease) {
        static Optional<SemanticVersion> parse(String version) {
            if (version == null || version.isBlank()) {
                return Optional.empty();
            }
            var matcher = SEMVER_PREFIX.matcher(version.trim());
            if (!matcher.matches()) {
                return Optional.empty();
            }
            return Optional.of(new SemanticVersion(
                    Integer.parseInt(matcher.group(1)),
                    Integer.parseInt(matcher.group(2)),
                    matcher.group(4) != null
            ));
        }
    }

    private record PluginConfigEntry(PluginConfiguration config, EpistolaPlugin plugin) {}

    private List<PluginConfigEntry> loadPluginConfigurations() {
        List<PluginConfigEntry> entries = new ArrayList<>();
        try {
            List<?> configurations = pluginService.findPluginConfigurations(
                    EpistolaPlugin.class, props -> true);
            for (Object config : configurations) {
                try {
                    PluginConfiguration pluginConfig = (PluginConfiguration) config;
                    EpistolaPlugin plugin = (EpistolaPlugin) pluginService.createInstance(pluginConfig);
                    entries.add(new PluginConfigEntry(pluginConfig, plugin));
                } catch (Exception e) {
                    log.warn("Failed to create plugin instance from configuration: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("Failed to load Epistola plugin configurations: {}", e.getMessage());
        }
        return entries;
    }
}
