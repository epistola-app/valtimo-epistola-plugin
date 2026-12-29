# Valtimo Compatibility

Which Valtimo platform versions each release of `valtimo-epistola-plugin` works with.

Two things are tracked, and they are not the same:

- **Tested against** — the exact Valtimo version a plugin release pins and is built/tested on (the single `valtimo` key in `gradle/libs.versions.toml`, with the frontend `@valtimo/*` packages matched). This is a fact, derivable from the release tag.
- **Compatible range** — the range of Valtimo versions a plugin release is _expected_ to work with, including older (backward) and newer (forward) versions. This is a judgement based on the Valtimo APIs the plugin actually uses and Valtimo's semantic-versioning guarantees — it is **not** derivable from the pin alone. A release is often forward-compatible with newer 13.x minors it was never built against, and may stay backward-compatible with somewhat older ones.

> Forward compatibility is best-effort. "Compatible range" means "no known incompatibility and the plugin only uses APIs stable across that range" — not "verified on every version in the range." When in doubt for a specific Valtimo version, run the `update-valtimo` skill, which reads the changelog between versions and reports impact, or build the test-app against that version.

## Matrix

| Plugin version                    | Tested against (Valtimo) | Compatible range (expected) | Notes                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| --------------------------------- | ------------------------ | --------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| next (unreleased, 1.1.0 or 2.0.0) | `13.59.0.RELEASE`        | `>=13.58.0, <14`            | **Raises the floor to 13.58.0.** 13.58 moved Valtimo to Spring Boot 4.1, Spring 7, Jackson 3 and Operaton 2; the plugin is built against them and cannot load on 13.57 or earlier. Frontend peer range `>=13.58.0 <14`; Angular 19, Carbon 5.57.6 and Form.io 4.19.5 unchanged. Plugin actions, properties, endpoints, Form.io components and stored shapes unchanged. 13.58→13.59 changelog-reviewed and diffed: bug and security fixes only, both BOMs identical apart from their own version, and of the 53 Valtimo modules the build uses only `audit`, `building-block`, `core`, `external-plugin` and `process-document` changed, all additively; `form`, whose `FormSubmissionService.handleSubmission` the composer's start-form write-back intercepts, is byte-identical. 13.59's external-plugin hardening (no `${…}` in an imported `*.externalplugin.json`) does not apply to this in-process plugin. |
| 1.0.6                             | `13.56.0.RELEASE`        | `>=13.21.0, <14`            | Same Valtimo and Form.io pins as 1.0.5. Fixes 1.0.5's admin usage overview, which failed with `NoSuchMethodError` on `CaseDefinitionId.getVersionTag()` in every host: shading semver4j had rewritten that call's return type. The version is now read from `CaseDefinitionId.toString()` (`key:version`, present in 13.21.0 and 13.56.0), and the build checks the shaded jar for any call into Valtimo carrying a relocated type.                                                                                                                                                                                                                                                                                                                                                                                                                                                                               |
| 1.0.5                             | `13.56.0.RELEASE`        | `>=13.21.0, <14`            | 13.55.1→13.56.0 changelog-reviewed: 13.56 adds contracts between external plugins (plugin SDK 1.1.0, not used by this in-process plugin) and refuses to delete a form a process link uses; 13.55.2 is image security fixes only. No plugin-SDK, process-link, PBAC, task, Form.io or form-flow change; Spring Boot, Angular, Carbon, Form.io and third-party pins identical to 13.55.1. semver4j is now shaded, so Valtimo's `contract` keeps the 5.6.0 it declares (every 13.x so far) instead of the plugin's 6.x.                                                                                                                                                                                                                                                                                                                                                                                              |
| 1.0.4                             | `13.55.1.RELEASE`        | `>=13.21.0, <14`            | Same Valtimo and Form.io pins as 1.0.3. The composer's write-back now reads the case definition from the document (`DocumentDefinition.Id.caseDefinitionId()`), present with the same signature in 13.21.0 and 13.55.1.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                           |
| 1.0.3                             | `13.55.1.RELEASE`        | `>=13.21.0, <14`            | 13.54→13.55.1 changelog-reviewed: OpenSearch index rework (2.7+, one-time reindex), dashboard keys, and form/IBAN fixes; no plugin-SDK, process-link, PBAC, task or form-flow change, and Spring Boot, Angular, Carbon and Form.io pins identical to 13.54.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 1.0.2                             | `13.54.0.RELEASE`        | `>=13.21.0, <14`            | Same Valtimo and Form.io pins as 1.0.1; no Valtimo-facing change.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| 1.0.1 (1.0.0)                     | `13.54.0.RELEASE`        | `>=13.21.0, <14`            | 13.51→13.54 changelog-reviewed: no plugin-SDK, process-link, PBAC-action, prefill or form-flow change, and Angular/Carbon/Form.io pins identical to 13.50. 13.54's stricter file rules (an unattached file belongs to its uploader; a case file needs case `view`) are enforced at Valtimo's REST endpoints, while `download-document`'s temporary resource is written and read by the engine; covered by `DownloadDocumentE2ETest`. 13.52 lets a boundary error event catch a BPMN error a plugin throws.                                                                                                                                                                                                                                                                                                                                                                                                        |
| 0.21.0                            | `13.50.0.RELEASE`        | `>=13.21.0, <14`            | **Floor verified against 13.21, not assumed:** the letter composer's form-flow support uses `ProcessDefinitionCaseDefinitionService.findByProcessDefinitionId`, `FormFlowService.findDefinitionOrNull(key, CaseDefinitionId)` and `FormDefinitionRepository.findByNameAndCaseDefinitionId`, and all three were checked in the published 13.21.0 jars with identical signatures. 13.45→13.50 changelog-reviewed; 13.50's tightened case `view` checks touch no endpoint the plugin calls. **13.48 needs `@valtimo/building-block-management` added explicitly**: `@valtimo/case-management` imports it without declaring it (#177). 13.47 ships `json-schema-validator` 1.x via `external-plugin`; the plugin now shades its 2.x copy, so it no longer constrains the host's version. Spring Boot/Angular/Form.io pins unchanged.                                                                                  |
| 0.20.0                            | `13.44.0.RELEASE`        | `>=13.21.0, <13.47.0`       | 13.43→13.44 changelog-reviewed. One undocumented interface change: `ValueResolverFactory` gained `preProcessValuesForNewDocument` in 13.43 (implemented as a pass-through; adds a method, so older Valtimo still loads the class). Form.io/Angular pins unchanged across the range.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                               |
| 0.12.0                            | `13.32.0.RELEASE`        | `>=13.21.0, <14`            | 13.22→13.32 changelog-reviewed: all additive, no floor-raising change, compiled/tested clean. Floor kept at 13.21 (`peerDependencies ^13.21.0`).                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| 0.3.0 – 0.9.4                     | `13.21.0.RELEASE`        | `>=13.21.0, <14`            | Targets the 13.x line; forward-compatible within 13.x barring breaking changes flagged by `update-valtimo`.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 0.1.x – 0.2.x                     | `13.4.1.RELEASE`         | `>=13.4.1, <13.21.0`        | Pre-13.21 baseline; superseded by 0.3.0.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                          |

**Known incompatibility: no 1.0.x release runs on Valtimo ≥ 13.58.0, and no release after 1.0.x runs below it.** 13.58.0 moved Valtimo to
Spring Boot 4, Jackson 3 and Operaton 2 in a minor release, and the interfaces the plugin implements
and calls (value resolvers, the plugin module, form flows) now take Jackson 3 types. A plugin built
for 13.57 or earlier fails to load on 13.58, and one built for 13.58 fails on 13.57 or earlier. This
supersedes the `<14` upper bound on the 1.0.x rows.

**1.0.1 is 1.0.0 republished, unchanged.** npm refuses the number `1.0.0` for the frontend (an
unpublished package from February 2026 used it), so 1.0.0 exists on Maven Central only. Install 1.0.1
for both.

**Known incompatibility: 0.18.0 – 0.20.0 do not start on Valtimo ≥ 13.47.0.** Those releases put
`com.networknt:json-schema-validator` 2.x on the host classpath, while Valtimo 13.47's
`external-plugin` module needs 1.x (`NoClassDefFoundError: com/networknt/schema/ValidationMessage`).
Upgrade the plugin; releases after 0.20.0 shade the validator. This supersedes the `<14` upper bound
on the 0.12.0 row for 0.18.0 and 0.19.x.

Backend versions use the `X.Y.Z.RELEASE` form; the frontend `@valtimo/*` packages use the matching `X.Y.Z`.

The supported frontend range assumes Angular 19 and the Form.io versions used throughout this Valtimo range: `@formio/angular@7.0.0` and `formiojs@4.19.5`. These are exact peer versions because separate Form.io installations create separate component registries. CI builds against the current pin and runs `pnpm singletons:check`; the 13.21 floor is maintained by limiting Epistola's compatibility adapter to the public APIs available at that version.

**Form.io coupling to watch on a major bump.** Every `@valtimo/components` release across the supported range (13.21 → 13.44) depends on exactly `formiojs@4.19.5`, so there is only one Form.io version in play. Two behaviours of that version are load-bearing for the task-id carrier (see [docs/formio-components.md](docs/formio-components.md)):

- `Component.getModifiedSchema` — persists only schema that _differs_ from the registered default, which is why `withPrefilledTaskIdCarrier` has to re-add the carrier after the filter. It is declared in Form.io's public typings and is overridden, not monkey-patched, so the coupling is scoped to the plugin's own three components. The override deliberately has **no fallback**: if a future Form.io drops or changes the method, `task-id-carrier.spec.ts` fails on the bump. Failing there is preferable to degrading silently, which would persist every component's full default schema and freeze those defaults at authoring time.
- The builder uniquifies component keys across a form (`epistolaTaskId` → `epistolaTaskId2`), so the carrier is matched on its `hidden` type plus source key, never on its key.

Re-check both when raising the Form.io version, not just when raising Valtimo — the pin is transitive through `@valtimo/components`.

## Epistola Suite compatibility (catalog wire schema)

Separate from Valtimo, the plugin also has a compatibility surface with **Epistola Suite**: the
bundled classpath catalogs it imports carry a catalog **wire `schemaVersion`**, and the suite
gates imports against its own `[baseline, current]` window. A catalog below the suite's baseline
is rejected with RFC-9457 `400 catalog-schema-too-old`.

| Plugin build  | Contract client (`client-spring3-restclient`) | Bundled catalog wire schema           | Compatible Epistola Suite                                           |
| ------------- | --------------------------------------------- | ------------------------------------- | ------------------------------------------------------------------- |
| next          | `client-spring4-restclient` `2.1.3`           | `4` (imported under `local/<tenant>`) | `>= 2.0.0, < 3`; **no 1.x**                                         |
| 1.0.2         | `2.0.0`                                       | `4` (imported under `local/<tenant>`) | `>= 2.0.0, < 3`; **no 1.x**                                         |
| 1.0.1 (1.0.0) | `2.0.0`                                       | `4` (imported under `local/<tenant>`) | `>= 2.0.0, < 3`; **no 1.x**                                         |
| 1.0.0-beta.1  | `2.0.0-beta.2`                                | `4` (imported under `local/<tenant>`) | a Suite serving contract `2.0.0-beta.2` (a pre-release); **no 1.x** |
| 1.0.0-alpha.1 | `2.0.0-alpha.5`                               | `4` (imported under `local/<tenant>`) | `2.0.0-alpha.1`; **no 1.x**                                         |
| 0.21.0        | `1.4.0`                                       | `4`                                   | `>= 1.0.0`                                                          |
| 0.20.0        | `1.3.1`                                       | `4`                                   | `>= 1.0.0`                                                          |
| 0.12.0        | `0.8.0`                                       | `4`                                   | `>= 0.26.0`                                                         |
| ≤ 0.11.x      | `0.6.0`                                       | `2`                                   | `<= 0.25.x` (broken on ≥ 0.26.0)                                    |

Notes:

- The suite's image automation can bump `epistola-suite` and the host (`demo-backend`)
  **independently**, so a suite catalog-wire baseline bump is a **breaking change for already-released
  plugin versions** — the catalog is compiled into the application image and cannot be re-exported by
  an operator; the fix is to ship a plugin/host build whose bundled catalogs target the new baseline.
- There is **no automated v2→v4 catalog migration** (the suite's migration chain is empty:
  `baseline == current == 4`); re-authoring the bundled catalogs is the only path.
- The floor is guarded in CI by `BundledCatalogSchemaVersionTest` (test-app) and a ZIP-level
  assertion in `EpistolaCatalogSyncServiceTest` — both pinned to the targeted wire schema, so a
  future suite baseline bump fails the build loudly instead of in production. See GitHub issue #71.
- The contract client must also keep **reading older servers**, which is separate from the wire
  schema: a contract release can add a response field that older servers never send. Contract
  `1.3.0` made one (`slug`) required, so its client rejected every response from a server older
  than `1.3.0`; this plugin skips it for `1.3.1`, which makes the field optional. The floor is
  guarded by `oldestSupportedServerTest`, which runs the mock-server integration test against
  contract `0.16.1` — the one Epistola Suite `1.0.0` serves. Raise it with the Suite floor.
- Contract **`2.0` is a break on the API, not on the wire floor.** The media type carries the major
  (`application/vnd.epistola.v2+json`), so a 2.x client is refused by every 1.x Suite with 406/415
  and there is no mixed range: the Suite floor _is_ the first Suite serving 2.0, and
  `oldestSupportedServerTest` runs against contract `2.0.0`, which Suite `2.0.0` (released
  2026-11-12) serves. A Suite serving a pre-release such as `2.0.0-rc.2` has the same API, and the
  admin page warns on it as on any pre-release. Two parts of 2.0.0 are optional for a server —
  `listCatalogTemplates` (a Suite may answer 501) and the `missing` member of `not-found` — and the
  plugin falls back where a Suite lacks them: one template listing per release, and its own
  diagnosis of a refusal. The catalog wire baseline is still `4` (`CatalogSchemaMigrator.BASELINE_VERSION`),
  so the bundled catalogs stay at wire 4 and the Suite migrates them to v8 on import, which needs
  a registry and namespace the v4 manifest does not have: the plugin sends
  `epistola.catalog-sync.registry`/`namespace` (default `local` and the tenant key padded to 3
  characters, which is what the Suite's 2.0 upgrade names the catalogs a tenant had; `local` needs
  no namespace grant). Verified against the released `epistola-suite:2.0.0-demo` image on
  2026-11-12: the test-app's sync imported both bundled catalogs as `local/demo/<key>`, and a
  bulk-letters case generated its letters, was correlated by the result collector and downloaded
  them.
- Stored process links survive 2.0 by lookup, not by migration: their `catalogId` is the 1.x key,
  and the plugin resolves it among the tenant's catalogs (`EpistolaServiceImpl.findCatalog`). Of
  several with that key it takes `local/<tenant key>/<key>`, the name the Suite's 2.0 upgrade gives
  a tenant's own catalog (`CatalogRef.select`), and refuses the key without it. New links store
  `registry/namespace/key` (`CatalogRef`).
- Contract `1.4.0` is **additive on both counts**: its new problem type
  (`template-data-invalid`, with `missingFields`/`invalidFields`), its `validateTemplateData`
  operation and its new schemas are all optional, and its catalog change only _loosens_ the
  page-header rules with no wire `schemaVersion` bump. Verified rather than assumed:
  `oldestSupportedServerTest` passes with the `1.4.0` client against a contract-`0.16.1` server, so
  neither the Suite floor nor the bundled catalog schema moves.

## Engine-integration dependency (correlation)

The plugin is otherwise built on Valtimo/Operaton **public** APIs. The one exception is the
auto-wiring of `EpistolaDocumentGenerated` catch-event correlation, which uses Camunda's **sanctioned
process-engine extension SPI**: a `ProcessEnginePlugin` (`org.operaton.bpm.engine.impl.cfg`) that
registers a `BpmnParseListener` (`org.operaton.bpm.engine.impl.bpmn.parser`) which calls
`ActivityImpl#addListener` to attach one public `ExecutionListener` to each catch event. These live in
`impl` packages but are the documented, long-stable extension points (`EpistolaProcessEnginePlugin`,
`EpistolaCatchEventParseListener`). The plugin deliberately avoids the more volatile internals — no PVM
graph traversal and no activity-behavior wrapping; all correlation logic (token resolution via the
public BPMN model + `ProcessLinkService`, completion, self-heal) is public-API only. If a future
Operaton changes this SPI, only those two small classes are affected; the declarative override
(`camunda:inputParameter epistolaWaitFor = ${<resultVar>.jobPath}`) keeps correlation working without
the auto-wiring.

If a future Operaton breaks the SPI, set `epistola.catch-event-auto-wiring.enabled=false` (default
`true`) to drop the `ProcessEnginePlugin` + `BpmnParseListener` beans entirely and fall back to the
declarative `epistolaWaitFor` mapping — no need to disable the whole plugin. This is a sub-flag of the
global `epistola.enabled` gate.

## Form-prefill dependency (task-context delivery)

The task-bound Formio components (preview, download) obtain the active user task id via a plugin
`ValueResolverFactory` (`com.ritense.valueresolver.ValueResolverFactory`, prefix `epistola:`)
that runs during Valtimo's server-side form prefill. This relies on two stable behaviours present
across the supported range: the public value-resolver SPI, and `PrefillFormService` passing the
`OperatonTask` as the resolver's `VariableScope` when prefilling a task form (so the resolver can read
the task's taskId/executionId/taskDefinitionKey). Both the per-task and bulk process-link endpoints prefill
through the same path, so this works regardless of how the task was opened. If a future Valtimo changes
the prefill scope or the value-resolver SPI, `EpistolaTaskValueResolverFactory` (and the embedded
carrier the components ship) is the single place to adjust.

## How to update this file

This matrix is **maintained by hand** — the "compatible range" column is a deliberate judgement and cannot be generated from the version pin.

- The `update-valtimo` skill updates the matrix as part of a Valtimo bump: it adds/extends a row for the new tested-against version and revisits the compatible range in light of the changelog it just reviewed.
- When making the plugin work across a wider range (see the backward/forward-compatibility guidance in `CLAUDE.md`), widen the "compatible range" here to record it.
- If a Valtimo release introduces a confirmed incompatibility, narrow the affected range and note it.
