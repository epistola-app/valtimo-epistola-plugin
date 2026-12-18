// SPDX-FileCopyrightText: Epistola Nederland B.V.
//
// SPDX-License-Identifier: EUPL-1.2

package com.ritense.valtimo.epistola.training.security

import com.ritense.valtimo.contract.security.config.HttpConfigurerConfigurationException
import com.ritense.valtimo.contract.security.config.HttpSecurityConfigurer
import com.ritense.valtimo.epistola.training.TraineeKeys
import org.springframework.http.HttpMethod
import org.springframework.http.HttpMethod.DELETE
import org.springframework.http.HttpMethod.GET
import org.springframework.http.HttpMethod.PATCH
import org.springframework.http.HttpMethod.POST
import org.springframework.http.HttpMethod.PUT
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.access.intercept.AuthorizationFilter
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher.pathPattern

/**
 * Widens the flat `hasAuthority(ADMIN)` HTTP gate Valtimo puts on process-link,
 * plugin-configuration, and case-definition management endpoints — confirmed directly from
 * Valtimo 13.44.0 source (`ProcessLinkHttpSecurityConfigurer`, `PluginHttpSecurityConfigurer`,
 * `CaseHttpSecurityConfigurer`, `InternalCaseHttpSecurityConfigurer`): none of these have a PBAC
 * hook, only this flat HTTP check — to also accept [TraineeKeys.TRAINEE_AUTHORITY].
 * [TraineeOwnershipInterceptor], [TraineeOwnershipRequestBodyAdvice] and
 * [TraineeOwnershipResponseBodyAdvice] then narrow a trainee down to only their own dossier (plus
 * read-only access to the shared template).
 *
 * **Trainees also carry real `ROLE_ADMIN`** (see [TraineeKeys.TRAINEE_AUTHORITY]'s KDoc), so this
 * widening is no longer what makes those endpoints reachable — real `ROLE_ADMIN` already does
 * that on its own. What it still does is give a stable, single place documenting *which*
 * endpoints a trainee is meant to reach, that [TraineeOwnershipInterceptor]'s per-request checks
 * can be read against.
 *
 * The case-definition management surface is every endpoint that is path-scoped directly by a
 * case-/document-definition key — case tabs, settings, list/task-list columns, widget/header
 * tabs, startable items, case export, internal status, configuration issues, dangling
 * plugin-configuration mappings, active-version toggling, and case-definition CRUD itself. Every
 * one of those endpoints is path-scoped, so [TraineeOwnershipInterceptor] can check ownership from
 * the URL alone — no body inspection needed there, unlike process-link.
 *
 * **Deliberately excluded from that surface, and actively hard-blocked instead** by
 * [TraineeAdminSurfaceGuardFilter] (registered below alongside [traineeProvisioningFilter]):
 *  - `POST .../case/import` / `.../case/import/preview` — arbitrary case-definition import from an
 *    uploaded file, with no case key in the URL to check ownership against before the import
 *    decides what key the result gets.
 *  - `ProcessDefinitionManagementHttpSecurityConfigurer`'s case-*unlinked* "system" process
 *    surface — a different configurer, out of scope for dossier administration.
 *
 * `GET .../case-definition/check` and `GET .../metroline/available-modes` were also excluded here
 * on the same "global, not case-specific" reasoning, but manual testing found that reasoning cuts
 * the other way for a *read*: their responses depend only on deployment-wide flags, never on the
 * caller's identity — see [TraineeAdminSurfaceGuardFilter]'s KDoc — so they're left reachable
 * rather than blocked (a trainee loading `/case-management` was getting a real 403 from the first
 * of them on every page load, not a hypothetical risk).
 *
 * `POST .../case-definition/draft` — Valtimo's own "create a new dossier" flow, behind
 * `/admin/dossiers` — was excluded (and originally hard-blocked) for the same "arbitrary,
 * unowned target" reasoning as `case/import` above, until it turned out to cut the other way too:
 * unlike an uploaded file's contents, the *creator* of a draft is knowable — Valtimo's own
 * `CaseDefinitionService.createCaseDefinitionDraft` already stamps `CaseDefinition.createdBy` from
 * the authenticated caller. [TraineeOwnershipRequestBodyAdvice] checks and caps this instead of
 * [TraineeAdminSurfaceGuardFilter] blocking it — see that advice's KDoc.
 *
 * The genuinely excluded ones above were safe to simply leave `ROLE_ADMIN`-only back when trainees
 * never had that authority — now that they do, "not widened" no longer means "unreachable," which
 * is exactly why [TraineeAdminSurfaceGuardFilter] exists: it hard-blocks these, plus every other
 * Valtimo admin surface with no PBAC hook and no per-resource scoping (Access Control, Translation
 * management, Choice fields, Object management configuration, global Forms/Decision-tables CRUD,
 * system processes, process migration, Logs, Case migration, Dashboard management), plus this plugin's
 * own admin page — see that class's KDoc for the full, source-verified list.
 *
 * **Needs empirical verification**: the *widening* above relies on Valtimo aggregating
 * [HttpSecurityConfigurer] beans in `@Order` sequence with first-match-wins `authorizeHttpRequests`
 * semantics, and on this bean's very low `@Order` (see `TrainingConfiguration`) actually making
 * these rules apply before Valtimo's own module configurers register their stricter ones for the
 * same paths — confirmed empirically for the endpoints listed in [WIDENED_ENDPOINTS] against a
 * real running app. The *blocking* in [TraineeAdminSurfaceGuardFilter] does not share this risk —
 * see that class's KDoc for why a filter-based block can't lose an ordering race the way an
 * `authorizeHttpRequests` widening can.
 */
class TrainingHttpSecurityConfigurer(
    private val traineeAdminAuthorityStripFilter: TraineeAdminAuthorityStripFilter,
    private val traineeProvisioningFilter: TraineeProvisioningFilter,
    private val traineeAdminSurfaceGuardFilter: TraineeAdminSurfaceGuardFilter,
    private val trainingFacilitySharedSecretAuthenticationFilter: TrainingFacilitySharedSecretAuthenticationFilter?,
) : HttpSecurityConfigurer {
    override fun configure(http: HttpSecurity) {
        try {
            http.authorizeHttpRequests { requests ->
                var registry = requests
                for ((method, path) in WIDENED_ENDPOINTS) {
                    registry = registry.requestMatchers(pathPattern(method, path)).hasAnyAuthority(*TRAINEE_OR_ADMIN)
                }
                for (path in WIDENED_PATHS) {
                    registry = registry.requestMatchers(pathPattern(path)).hasAnyAuthority(*TRAINEE_OR_ADMIN)
                }
            }
            // First of the training filters: everything after it — the HTTP gate below and every
            // PBAC check in the controllers — must see a trainee without ROLE_ADMIN.
            http.addFilterBefore(traineeAdminAuthorityStripFilter, AuthorizationFilter::class.java)
            // Registered first so it sets the SecurityContext, when its header matches, before
            // traineeProvisioningFilter/traineeAdminSurfaceGuardFilter read it below — both are
            // no-ops for this principal anyway (it never carries TraineeKeys.TRAINEE_AUTHORITY),
            // but the read must still see an already-authenticated ROLE_ADMIN context to let the
            // request past the authorizeHttpRequests decision that follows.
            trainingFacilitySharedSecretAuthenticationFilter?.let {
                http.addFilterBefore(it, AuthorizationFilter::class.java)
            }
            http.addFilterBefore(traineeProvisioningFilter, AuthorizationFilter::class.java)
            http.addFilterBefore(traineeAdminSurfaceGuardFilter, AuthorizationFilter::class.java)
        } catch (e: Exception) {
            throw HttpConfigurerConfigurationException(e)
        }
    }

    companion object {
        private const val PLUGIN_CONFIGURATION_URL = "/api/v1/plugin/configuration"
        private const val PROCESS_LINK_URL = "/api/v1/process-link"

        private const val MANAGEMENT_CASE_DEFINITION_URL = "/api/management/v1/case-definition"
        private const val MANAGEMENT_CASE_LIST_COLUMN_URL = "/api/management/v1/case/{caseDefinitionName}/list-column"
        private const val MANAGEMENT_TASK_LIST_COLUMN_URL = "/api/management/v1/case/{caseDefinitionName}/task-list-column"
        private const val MANAGEMENT_TASK_LIST_COLUMN_V2_URL = "/api/management/v2/case/{caseDefinitionName}/task-list-column"
        private const val MANAGEMENT_TAB_URL =
            "/api/management/v1/case-definition/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/tab"
        private const val MANAGEMENT_WIDGET_TAB_URL =
            "/api/management/v1/case-definition/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/widget-tab"
        private const val MANAGEMENT_HEADER_WIDGET_URL =
            "/api/management/v1/case-definition/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/header-widget"
        private const val MANAGEMENT_STARTABLE_ITEMS_URL =
            "/api/management/v1/case-definition/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/startable-item"
        private const val MANAGEMENT_INTERNAL_STATUS_URL = "/api/management/v1/case-definition/{caseDefinitionName}/internal-status"

        private val TRAINEE_OR_ADMIN = arrayOf(TraineeKeys.ADMIN_AUTHORITY, TraineeKeys.TRAINEE_AUTHORITY)

        private val WIDENED_ENDPOINTS: List<Pair<HttpMethod, String>> =
            buildList {
                // Plugin configuration (PluginHttpSecurityConfigurer)
                add(GET to PLUGIN_CONFIGURATION_URL)
                add(POST to PLUGIN_CONFIGURATION_URL)
                add(PUT to "$PLUGIN_CONFIGURATION_URL/{pluginConfigurationId}")
                add(DELETE to "$PLUGIN_CONFIGURATION_URL/{pluginConfigurationId}")

                // Process link (ProcessLinkHttpSecurityConfigurer)
                add(GET to PROCESS_LINK_URL)
                add(GET to "$PROCESS_LINK_URL/types")
                add(POST to PROCESS_LINK_URL)
                add(PUT to PROCESS_LINK_URL)
                add(DELETE to "$PROCESS_LINK_URL/{processLinkId}")

                // Case-definition CRUD / settings / active-version (CaseHttpSecurityConfigurer)
                add(GET to MANAGEMENT_CASE_DEFINITION_URL) // bare list — response-filtered, see TraineeOwnershipResponseBodyAdvice
                add(GET to "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionName}/version")
                add(GET to "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/configuration-issues")
                add(
                    GET to
                        "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/dangling-plugin-configurations",
                )
                add(
                    PUT to
                        "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/plugin-configuration-mappings",
                )
                add(GET to "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/settings")
                add(PATCH to "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/settings")
                add(GET to "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}")
                add(POST to "$MANAGEMENT_CASE_DEFINITION_URL/{caseDefinitionKey}/version/{caseDefinitionVersionTag}/active")
                add(GET to "$MANAGEMENT_CASE_DEFINITION_URL/{key}/version/{version}")
                add(DELETE to "$MANAGEMENT_CASE_DEFINITION_URL/{key}/version/{version}")
                add(PATCH to "$MANAGEMENT_CASE_DEFINITION_URL/{key}/version/{version}")
                add(POST to "$MANAGEMENT_CASE_DEFINITION_URL/{key}/version/{version}/finalize")
                add(GET to "$MANAGEMENT_CASE_DEFINITION_URL/{key}/version/{version}/finalizable")

                // List columns / task list columns
                add(GET to MANAGEMENT_CASE_LIST_COLUMN_URL)
                add(POST to MANAGEMENT_CASE_LIST_COLUMN_URL)
                add(PUT to MANAGEMENT_CASE_LIST_COLUMN_URL)
                add(DELETE to "$MANAGEMENT_CASE_LIST_COLUMN_URL/{columnKey}")
                add(GET to MANAGEMENT_TASK_LIST_COLUMN_URL)
                add(POST to MANAGEMENT_TASK_LIST_COLUMN_URL)
                add(POST to MANAGEMENT_TASK_LIST_COLUMN_V2_URL)
                add(PUT to "$MANAGEMENT_TASK_LIST_COLUMN_URL/{columnKey}")
                add(DELETE to "$MANAGEMENT_TASK_LIST_COLUMN_URL/{columnKey}")

                // Case tabs
                add(POST to MANAGEMENT_TAB_URL)
                add(PUT to MANAGEMENT_TAB_URL)
                add(PUT to "$MANAGEMENT_TAB_URL/{tabKey}")
                add(DELETE to "$MANAGEMENT_TAB_URL/{tabKey}")
                add(GET to "$MANAGEMENT_TAB_URL/{tabKey}")
                add(GET to MANAGEMENT_TAB_URL)

                // Case export (read-only, own dossier only — import stays excluded, see class KDoc)
                add(GET to "/api/management/v1/case/{caseDefinitionName}/version/{caseDefinitionVersion}/export")

                // Widget tabs / header widgets
                add(GET to "$MANAGEMENT_WIDGET_TAB_URL/{tabKey}")
                add(POST to "$MANAGEMENT_WIDGET_TAB_URL/{tabKey}")
                add(POST to MANAGEMENT_HEADER_WIDGET_URL)
                add(GET to MANAGEMENT_HEADER_WIDGET_URL)
                add(PUT to MANAGEMENT_HEADER_WIDGET_URL)
                add(DELETE to MANAGEMENT_HEADER_WIDGET_URL)

                // Startable items
                add(GET to MANAGEMENT_STARTABLE_ITEMS_URL)
                add(POST to MANAGEMENT_STARTABLE_ITEMS_URL)
                add(DELETE to "$MANAGEMENT_STARTABLE_ITEMS_URL/{itemKey}/version/{versionTag}")
                add(DELETE to "$MANAGEMENT_STARTABLE_ITEMS_URL/{itemKey}")
                add(PUT to "$MANAGEMENT_STARTABLE_ITEMS_URL/order")
                add(GET to "$MANAGEMENT_STARTABLE_ITEMS_URL/{itemKey}/version/{versionTag}/properties")
                add(GET to "$MANAGEMENT_STARTABLE_ITEMS_URL/{itemKey}/properties")
                add(PUT to "$MANAGEMENT_STARTABLE_ITEMS_URL/{itemKey}/version/{versionTag}")
                add(PUT to "$MANAGEMENT_STARTABLE_ITEMS_URL/{itemKey}")

                // Internal status (InternalCaseHttpSecurityConfigurer)
                add(GET to MANAGEMENT_INTERNAL_STATUS_URL)
                add(POST to MANAGEMENT_INTERNAL_STATUS_URL)
                add(PUT to MANAGEMENT_INTERNAL_STATUS_URL)
                add(PUT to "$MANAGEMENT_INTERNAL_STATUS_URL/{internalStatusKey}")
                add(DELETE to "$MANAGEMENT_INTERNAL_STATUS_URL/{internalStatusKey}")

                // Read-only, instance-wide lookups the process-link and case editors fill their
                // pickers from (plugin definitions and their actions, value resolvers, process
                // beans, form-flow registry, building blocks). Needed since trainees lost
                // ROLE_ADMIN server-side (TraineeAdminAuthorityStripFilter); none of them returns
                // case data or changes anything.
                add(GET to "/api/v1/plugin/definition")
                add(GET to "/api/v1/plugin/definition/{pluginDefinitionKey}/action")
                add(GET to "/api/v1/process-link/plugin")
                add(GET to "/api/v1/process-link/form-flow-definition")
                add(GET to "/api/management/v1/value-resolver")
                add(GET to "/api/management/v1/process-bean")
                add(GET to "/api/management/v1/process-bean/{beanName}")
                add(GET to "/api/management/v1/form-flow/registry")
                add(GET to "/api/management/v1/form-flow-definition/schema")
                add(GET to "/api/management/v1/building-block")
                add(GET to "/api/management/v1/building-block/search")
                add(GET to "/api/management/v1/building-block/{key}/version/**")
                add(GET to "/api/management/v1/search-engine")

                // Read-only lookups the Admin → Dossiers screens load on open: the case-definition
                // groups on the overview, and a case type's document definition (its JSON schema)
                // on its detail page. Without them every trainee who opened either got a 403 toast.
                // Neither returns case data; changing a document definition stays ROLE_ADMIN-only.
                add(GET to "/api/management/v1/case-definition-group")
                add(GET to "/api/management/v1/document-definition/{name}")
            }

        /**
         * Whole prefixes, any method. The case-scoped management surface: every endpoint under
         * these names its case type in the path, and [TraineeOwnershipInterceptor] (registered for
         * the same prefixes in [TrainingWebConfig]) allows a trainee to change only their own and
         * to read only their own or a shared one — and refuses a mutation under them that names no
         * case type. Covers forms, form flows, process definitions, decision tables, case tags,
         * ZGW/document settings and the rest of the per-case editors without listing each one.
         * The global, non-case-scoped siblings (e.g. `/api/management/v1/form`) are not under these
         * prefixes and stay ROLE_ADMIN-only or blocked by [TraineeAdminSurfaceGuardFilter].
         *
         * Plus this plugin's own configurator endpoints (`EpistolaHttpSecurityConfigurer`, ROLE_ADMIN
         * there), which a trainee needs to author an Epistola action on their own dossier:
         * everything under `configurations` is scoped by plugin-configuration id in [TraineeOwnershipInterceptor],
         * `evaluate-mapping` by document in [TraineeOwnershipRequestBodyAdvice]; the rest are
         * read-only lookups (process variables, suggestions, functions, JSONata validation, the
         * mapping stored on a process link).
         */
        private val WIDENED_PATHS: List<String> =
            listOf(
                "/api/management/v1/case-definition/*/**",
                "/api/management/v1/case/*/**",
                "/api/management/v2/case/*/**",
                "/api/v1/plugin/epistola/configurations/**",
                "/api/v1/plugin/epistola/process-variables",
                "/api/v1/plugin/epistola/variable-suggestions",
                "/api/v1/plugin/epistola/expression-functions",
                "/api/v1/plugin/epistola/validate-jsonata",
                "/api/v1/plugin/epistola/evaluate-mapping",
                "/api/v1/plugin/epistola/process-link-mapping",
                "/api/v1/plugin/epistola/letter-readers",
            )
    }
}