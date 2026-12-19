# Valtimo Epistola Plugin

## Before committing

Run `pnpm format` before every `git commit` that touches `.md`, `.yaml`, `.yml`, `.ts`, or `.json` files — `pnpm format:check` is the gate CI runs, easier to fix locally than to chase down after pushing. Other pre-push gates (`pnpm test`, `./gradlew :backend:plugin:test`, `pnpm build`) are listed in [Testing](#testing).

Two changelogs. `CHANGELOG.md` is the plugin's: it is bundled with the plugin and shown on its admin page, so it lists only what changes for someone who installs the plugin. Changes to the test app (`test-app/`: demo case types, bundled demo catalogs, its frontend, its tests) go in `test-app/CHANGELOG.md`. A change that touches both gets an entry in each, each saying what it means for that reader.

## Build Order

The frontend plugin must be built BEFORE the test-app frontend:

1. **Build plugin library** (outputs to `frontend/plugin/dist/`):

   ```bash
   cd frontend/plugin && pnpm build
   ```

2. **Start test-app frontend** (references plugin via pnpm `workspace:*`):

   ```bash
   cd test-app/frontend && pnpm start
   ```

3. **Start test-app backend** (can run independently):
   ```bash
   ./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev'
   ```

## Development Scenarios

### Scenario 1: Full local stack (both from source)

Best for cross-repo development when changing both Epistola and the plugin.

```bash
# Epistola infrastructure (Postgres 4001, Keycloak 8080)
cd repos/epistola-suite/apps/epistola/docker && docker compose up -d

# Epistola app (port 4000). Since 2.0 demo mode is an app of its own (:apps:epistola-demo),
# and `local` points it at the infrastructure above.
cd repos/epistola-suite
pnpm install && pnpm build
./gradlew :apps:epistola-demo:bootRun --args='--spring.profiles.active=demo,local,localauth'

# Plugin infrastructure (Postgres 5432, Keycloak 8081)
cd repos/valtimo-epistola-plugin/docker && docker compose up -d

# Valtimo backend (port 8080, connects to Epistola on 4000)
cd repos/valtimo-epistola-plugin && ./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev'

# Valtimo frontend (port 4200)
cd repos/valtimo-epistola-plugin/frontend/plugin && pnpm build
cd ../../test-app/frontend && pnpm install && pnpm start
```

### Scenario 2: Epistola only

For working on Epistola without the plugin.

```bash
cd repos/epistola-suite/apps/epistola/docker && docker compose up -d
./gradlew :apps:epistola-demo:bootRun --args='--spring.profiles.active=demo,local,localauth'
```

### Scenario 3: Plugin + Epistola container

For plugin development without building Epistola from source.

```bash
# Start infra + Epistola container (port 4000)
cd repos/valtimo-epistola-plugin/docker
docker compose --profile server up -d

# Valtimo backend (port 8080, connects to Epistola on 4000)
./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev'

# Valtimo frontend
cd frontend/plugin && pnpm build
cd ../../test-app/frontend && pnpm install && pnpm start
```

### Infrastructure ports

| Service            | Epistola stack | Plugin stack              |
| ------------------ | -------------- | ------------------------- |
| PostgreSQL         | 4001           | 5432                      |
| Keycloak           | 4002           | 8081                      |
| App                | 4000 (Gradle)  | 8080 (Valtimo backend)    |
| Frontend           | —              | 4200                      |
| Epistola container | —              | 4000 (`--profile server`) |
| Epistola mock      | —              | 4010 (`--profile mock`)   |

## Project Structure

```
frontend/
  plugin/          # Angular plugin library (@epistola.app/valtimo-plugin)
backend/
  plugin/          # Spring Boot plugin (app.epistola.valtimo:epistola-plugin)
test-app/
  frontend/        # Full Valtimo frontend for development
  backend/         # Full Valtimo backend for development
docker/            # Docker compose for local dependencies
```

## Important Notes

- **Frontend changes**: After rebuilding the plugin, just restart the test-app frontend (no `pnpm install` needed thanks to `workspace:*` symlink):
  ```bash
  cd frontend/plugin && pnpm build
  cd ../../test-app/frontend && pnpm start
  ```
- **Package name**: Epistola client uses `app.epistola.client` (not `io.epistola`)
- **`$form` in a form flow is one step's data**: the preview component's `overrideMapping` is evaluated against `this.root.data` — the currently rendered form. To read a field submitted on an _earlier_ step, re-declare a component with the same key on the later step (a `hidden` one is fine). Valtimo prefills each step's form from the flow's merged submission data (`FormFlowInstance.getSubmissionDataContext()` → `FormDefinition.preFill`), so the re-declared component arrives with the earlier value in its `defaultValue` and Formio copies it into `root.data`. Without that carrier the reference is simply undefined and the mapping silently falls back. A hidden carrier fires neither `change` nor `focusout`, so it is picked up by the preview's initial compute, not by auto-refresh. Guarded by `FormFlowDemoConfigurationTest`.
- **Form flows write to the case document**: `valtimoFormFlow.completeTask(additionalProperties, step.submissionData)` — the **two-argument** overload — defaults its save path to `doc:/submission`, so it writes the completing step's submission data onto the case document before completing the task. A document definition with `additionalProperties: false` that does not declare `submission` therefore rejects the write, the `onComplete` expression throws, and the task never completes — surfacing as a 500 (_"Error while executing expression"_) on the final step, not as a schema error. Either declare `submission` on the schema or pass an explicit mapping as the third argument. Guarded by `FormFlowDemoConfigurationTest`.
- **A form flow does not resolve `pv:` keys**, which is the trap behind the one above. Outside a flow, Valtimo resolves a form field keyed `pv:x` onto a process variable on submit; a flow does not. `completeTask`'s **three-argument** overload takes a `Map<String, String>` of _value-resolver target_ → _JSON pointer into the completing step's submission_ — verified against 13.47 (`JsonPointer.valueOf` + `ValueResolverService.handleValues`), and the two-argument overload is just `{"doc:/submission": ""}`, which is why it writes the whole submission to one path. So a component whose value a service task must read needs the mapping spelled out:
  ```
  ${valtimoFormFlow.completeTask(additionalProperties, step.submissionData,
      {'pv:epistolaFlowLetter':'/pv:epistolaFlowLetter'})}
  ```
  And because only the **completing** step's submission is mapped, a value chosen on an earlier step needs the hidden same-key carrier described above to reach it — `kies-brief-flow` uses both, and without either the generate task fails with _"No composed letter on process variable"_ and the task never completes.
- **Stale `epistola-suite:latest`**: a locally cached image can predate the pinned contract client (`epistola-client` in `gradle/libs.versions.toml`). The symptom is not a version error but a **500 on `/templates`** — the older response omits `page`, which the generated client requires as non-nullable. `docker pull` before blaming the plugin, and check `docker inspect <container> --format '{{index .Config.Labels "org.opencontainers.image.version"}}'` against [COMPATIBILITY.md](COMPATIBILITY.md).
- **Demo mode is a separate image**: the compose stack and the README's `docker run` flow both run `SPRING_PROFILES_ACTIVE=demo,localauth`, and since Suite **1.3.0** demo mode ships only in `epistola-suite:{version}-demo` — the plain image refuses to start ("this image does not contain demo mode"), on purpose, so a production install cannot be demoted by configuration. A locally cached 1.2.0 `:latest` still has demo built in, so this breaks only where the image is pulled fresh: a new machine, or CI. Use a pinned 2.x `-demo` tag (compose defaults to `2.0.0-demo`), not `latest-demo`, which follows the Suite's majors. Suite 2.0 also refuses `localauth` with its shipped local passwords, so set `LOCAL_AUTH_ADMIN_PASSWORD`/`LOCAL_AUTH_USER_PASSWORD` (compose and the README do).
- **Contract 2.0 and catalog references**: the client is `2.0.0`, and a 2.x client
  sends the v2 media type, which every 1.x Suite refuses (406/415) — so plugin 1.x needs Suite
  2.x (2.0.0, released 2026-11-12, is the floor). `listCatalogTemplates` and
  `not-found`'s `missing` are optional for a 2.0.0 server, so the plugin keeps falling back where a
  Suite lacks them; `oldestSupportedServerTest` runs against 2.0.0. A catalog is named `registry/namespace/key` (`CatalogRef`); a process link's `catalogId`
  saved against 1.x is the bare key and is resolved by listing the tenant's catalogs
  (`EpistolaServiceImpl.findCatalog`): of several with that key, `local/<tenant key padded to 3>/<key>`,
  which is what the Suite's 2.0 upgrade names a tenant's own catalogs (`CatalogRef.select`), else 409. The admin usage overview flags a bare key with what it resolves to, and the catalog sync names
  a pre-v8 bundled catalog the same way by default, so it lands on the migrated catalog. Every `EpistolaService`
  method still takes that one `catalogId` string — don't thread registry/namespace through callers.
  Reads go through a **release**; there is no "latest" alias in the path. With an environment
  (the configurator's `environmentId`, else the configuration's `defaultEnvironmentId`;
  `anyEnvironment=true` for an expression) catalogs are what `listEnvironmentDeployments` serves and
  the release is its deployed draft, else its highest deployed release (`ReleaseVersions`) —
  dependencies are used by an environment without being deployed, so they are not offered. Without
  one, every catalog, read from the highest release, else the newest draft; the contract cannot
  tell a dependency-only catalog apart there. A generate link's `versionRange` is **JSONata**, like
  `environmentId` (ADR 0009; a fixed range is `"^1.4.0"`): it selects the highest released release
  that satisfies it, of those deployed when there is an environment, never a draft, and must
  evaluate to a string (`VersionRanges.ofExpressionResult` refuses a number). For environment,
  range and variant alike, `""` is the deliberate "none" and an expression producing **no value fails**
  (an incident at the step) — never a silent fallback. The step's diagnosis is in the incident's
  **stack trace**; the incident's message is Valtimo's _"Failed to invoke event listener method"_,
  because Valtimo's reflective action call wraps it twice (a Valtimo defect, deliberately not
  worked around: [docs/valtimo-upstream-issues.md](docs/valtimo-upstream-issues.md)); a test that
  calls an action directly cannot see that; `$plugin.defaultEnvironmentId` (`PluginBinding`) is
  the explicit one. A top-level JSONata `null` is indistinguishable from a missing path, so it cannot
  carry meaning (ADR 0009, second addendum). Generation and
  preview send it for the server to resolve. **Configurators never resolve per lookup**: they ask
  `/design-scope` once (falling back catalog-wide where the link would render nothing, with
  `problems`), and every lookup sends its `read` selection. A catalog-wide `read` must go out as
  `anyEnvironment=true` — without an environment parameter the server substitutes the default
  environment (`epistola-plugin.service.spec.ts`). `/catalogs` lists every catalog, marked with
  `deployedToEnvironment`, not narrowed. semver4j's default parser also accepts Ivy ranges and `latest`, which the contract
  does not: `VersionRanges` restricts it to npm's processors and refuses a range semver4j would
  silently read as matching nothing. Statuses arrive lowercase (`in-progress`) and are normalised to the
  1.x form on process variables (`GenerationJobStatus.normalize`), because BPMN gateways compare
  against `COMPLETED`. Resource addresses are `key` everywhere; `id`/`slug` are gone.
  `oldestSupportedServerTest` runs the mock-server test against the oldest contract a supported
  Suite serves (2.0.0); it is part of `check`/`build`, not `test`.
- **Valtimo 13.58 is Spring Boot 4 / Jackson 3 / Operaton 2**, and three traps follow from it:
  - **The Epistola client must be `client-spring4-restclient`**, the contract's Spring 7 /
    Jackson 3 build. The Spring 6 build (`client-spring3-restclient`) compiles and starts here but
    misbehaves: Spring's own Jackson 3 converter sits ahead of the client's and writes unset fields
    as `null` (the contract reads `"registry": null` as a blank name), and its `Serializer`
    registers every Jackson module, so Operaton 2's Scala module turns problem extensions into
    Scala collections. `EpistolaApiClientFactoryJsonTest` fails on the first.
  - **Jackson 3 accessors are strict**: `asText()` on an object or array, `textValue()` on a
    non-string and `asInt()` on non-numeric text throw instead of defaulting. Guard with a type
    check or use the defaulting form (`asText("")`).
  - **In Kotlin, `jsonNode.map { }` maps the node itself**: Jackson 3 added a member
    `map(Function)`, which beats the Iterable extension. It usually still compiles. Use
    `jsonNode.values().map { }`.
- **Plugin properties**: Backend `@PluginProperty` keys must match frontend field names exactly
- **Translations**: Add both `nl` and `en` translations in `epistola.specification.ts`
- **Letter composer** (`epistola-letter-composer`, stable since 1.0): pick a letter from a configured
  list, fill in what the case cannot supply, preview it, and let one
  `epistola-generate-dynamic-document` task render it. Where it is used is **derived, never
  authored** — a task form fills the `epistola:taskId` carrier and a start form does not, so one
  configuration serves both; a start form's process is discovered server-side from the composers on
  start forms, narrowed to what the caller may start. It is a module of its own
  (`app.epistola.valtimo.composer`, `lib/composer/`), switchable with
  `epistola.composer.enabled=false`, and nothing else in the plugin depends on it.
  - **The stored shapes are part of 1.x's stability promise.** The two that outlive the code that
    wrote them — a component's settings in a form definition, and the chosen letter on a process
    variable — carry a `schemaVersion`. Read it through `ComposerSchema` (mirrored in
    `composer-schema.ts`): absent means 1, and anything newer than `CURRENT` is refused with a
    message naming both versions rather than half-read. A shape change within 1.x raises `CURRENT`
    **and keeps reading every older version** (as schema ≤3 settings are read today); keep the two
    constants in step. The version is written back in `getModifiedSchema`, like `prefill: false`
    and the hidden carriers — Form.io drops schema equal to the registered default, and losing it
    would make every saved component look like it predates the field.
  - **One key on the form, not five**: everything the component stores lives under `epistola`
    (`letterSet`, `dataMapping`, `writeBack`, `askOptionalFields`, `schemaVersion`). That object is
    shared with Form.io's own properties and with any other custom component on the form, so the
    plugin claims one namespace rather than five generic names. `prefill` stays outside it — it is
    Form.io's property. The parser still reads the settings flat when the namespace is absent, for
    hand-written forms. The **letter on the process variable keeps a plain `schemaVersion`**:
    nothing shares that variable, and a process may write one by hand (`ComposerSchema.FIELD` vs
    `COMPONENT_FIELD`).
  - **A catalog belongs to the letter, not the set**: `letterSet.catalogId` is only the default,
    and `templates[].catalogId` overrides it. Use `configuration.catalogFor(templateId)` or the
    offered letter's own `catalogId()` — never `configuration.catalogId()`, which is the default.
  - **So does a release; the environment belongs to the set.** `letterSet.environmentId` (else the
    plugin's `defaultEnvironmentId`) is where every letter renders; `letterSet.versionRange` is a
    range over the **set's catalog** and reaches only letters in it, `templates[].versionRange`
    overrides it. The parser resolves the range onto `OfferedTemplate.versionRange`, and the service
    evaluates both into a `Placement` (environment else the plugin default); prepare returns them and the browser copies them onto the
    letter variable, because `generate-dynamic-document` cannot consult the composer. Template
    reads, preview and generation must all use the same pair. Since schema 4 both are JSONata,
    evaluated with the case in `LetterComposerService.place`; the parser quotes a schema ≤3 plain
    value, and the builder migrates a component to 4 when it is opened
    (`migrateLetterSetToExpressions`) — values and version must move together, or `"acceptatie"`
    reads as an environment named with its quotes.
  - See [docs/letter-composer.md](docs/letter-composer.md) and
    [ADR 0006](docs/adr/0006-letter-composer-configuration.md).
- **Rich text** ([docs/rich-text.md](docs/rich-text.md), [ADR 0008](docs/adr/0008-rich-text-inputs.md)):
  a field whose `$ref` is Epistola's `richtext-{inline,block}-v1.json` URL takes a ProseMirror
  document, while the case keeps text in a format of its own. The plugin translates, and three rules
  hold it together:
  - **A value says its own format.** A mapping converts in `$richText(value, format)`; mapped data
    is never converted afterwards, so a bare string in a rich-text field is refused. The plugin's
    own editor, the composer, submits what was typed as a tagged value,
    `{"$richText": {"format", "kind", "value"}}`, built by the frontend's `tagRichText` from the
    `epistolaRichText` marker `FormioFormGenerator` puts on each rich-text component. The client
    (`EpistolaServiceImpl`, via `RichTextValues`) turns tags into documents while building the
    generate and preview requests, so every path is covered without a wrapper or a contract read.
    Anything that hands typed rich text to a person or the case — write-back — unwraps it first
    (ADR 0008, Revision).
  - **Never guess a string's format.** It comes from `$richText(value, format)` or from the tag the
    editor wrote.
  - **Send only what passes `ProseMirrorSanitizer`.** Each format's tests validate its output
    against Epistola's own schemas, read from the `epistola-catalog` test dependency at the pinned
    contract version.

  Formats (`RichTextFormat`: parse, write back) and editors (`RichTextEditor`: the Form.io
  component) are separate extension points. The default format is `html`, and it is configuration:
  changing it changes what the editors write.

  Parsing is jsoup (HTML) and commonmark-java (markdown), plain dependencies, deliberately not
  shaded (ADR 0008 says why). The plugin only walks their trees.

  **A list without bullets, or italics standing upright, in CKEditor is Valtimo's CSS, not the
  editor.** Carbon's global reset (`ol, ul { list-style: none }`, and `font: inherit` on `em`/`i`)
  removes them, Valtimo restores markers only for its text widget, and Form.io assumes Bootstrap
  kept them. The plugin re-adds them scoped to `.ck-content` (`utils/ckeditor-content-styles.ts`);
  the evidence is in docs/rich-text.md. Check that file before "fixing" editor styling elsewhere.

- **Feature toggle**: The plugin can be disabled per environment from a single build artifact.
  - **Backend**: `epistola.enabled=false` (Spring property, defaults to `true`). Disables auto-configuration — no beans, no endpoints, no result collector, and no catch-event auto-wiring (the engine SPI is never registered). Verified by `EpistolaCatchEventAutoWiringConfigTest`.
  - **Catch-event auto-wiring sub-flag**: `epistola.catch-event-auto-wiring.enabled=false` (defaults to `true`, nested under `epistola.enabled`). Drops only the engine-SPI beans (`EpistolaProcessEnginePlugin` + `EpistolaCatchEventParseListener`) so correlation falls back to declarative `epistolaWaitFor` `camunda:inputParameter` mappings — an escape hatch if a future Operaton breaks the SPI, without disabling the whole plugin.
  - **Frontend**: `EPISTOLA_ENABLED=false` (container env var, substituted into `assets/config.js` via the Dockerfile entrypoint, defaults to `true`). The plugin library reads `window['env']['epistolaEnabled']` at runtime via the exported `isEpistolaEnabled()` helper. `EpistolaPluginModule.forRoot()` stays unconditional in the host's `imports`; its `ENVIRONMENT_INITIALIZER` short-circuits when disabled, the `/epistola` route guard redirects to `/`, and `epistolaPluginSpecification.pluginId` stops matching the backend `epistola` definition. Keep `PLUGINS_TOKEN` static (`useValue`) in host apps; do not push optional-loading conditionals into installer-facing app-module wiring.
  - Set both flags `false` per environment to fully hide the plugin (no admin menu, no admin page, no plugin picker entry, no process-link action types). On environments where the plugin was previously active, remove existing plugin configurations and process links **before** disabling — otherwise stored references remain in the database and will surface stale entries that fail on API calls if the plugin is re-enabled.

## Interception of Valtimo internals must be compile-checked

Where the plugin hooks a Valtimo method — an aspect's pointcut, a bean it decorates — the pointcut
is a **string**, so nothing in the compiler looks at it. A renamed method, an added parameter or two
swapped ones stop it matching and the feature silently stops happening. Browser suites would notice,
and they run nightly rather than on a pull request.

So pair every such hook with a test that does both of these:

- **A stub that `implements` the interface**, which makes the signature compile-checked: a bump that
  changes it fails the build instead of going quiet.
- **A call through the Spring proxy**, which exercises the pointcut and its `args(…)` binding for
  real, rather than calling the advice as a plain method.

`ComposerStartFormWriteBackPointcutTest` is the worked example, and each of the three breakages was
verified by making it. `TaskCompletedEvent` is covered by accident: tests construct it, so a changed
accessor already fails to compile.

## Never log personal data

A letter's values, a case document's content, a form submission and a template's data are **personal
data** — names, identifiers like a BSN, addresses, the text of a decision about someone. None of it
belongs in a log, at any level. `DEBUG` is not an exemption: it is enabled in the test-app and on
plenty of real installations.

What to log instead: **keys, destinations, counts, ids and class names.** `Template data keys: [naam,
adres]` answers what a log is for; `Template data: {naam=Jansen}` is a disclosure. `ComposerWriteBackService`
is the worked example — it names the destination at fault and the failure's class, and nothing else.

Two vectors that are easy to miss:

- **`e.getMessage()` from a downstream library.** Valtimo's refused write reads `Failed to handle
  values … Values: {/besluit/x=gegrond}` — the value is in the message. So a message from outside
  this plugin is not safe to log just because our own format is.
- **An attached cause.** `new SomeException(msg, cause)` puts that message into every log that
  prints the stack trace, which for anything propagating out of a web request is all of them. Where
  a failure carries data, raise it **without** the cause and name the root cause's class instead
  (`ComposerWriteBackService.describe`).

The cost is real: a class name diagnoses less than a message, and transient-versus-permanent can
become invisible. Prefer losing that to leaking, and recover it with redaction only if the
redaction fails closed.

**A log is not the same as a message shown to someone.** A log crosses the case's authorization
boundary: it goes to operators, aggregators and anyone with access to the host, none of whom were
granted anything on that case. A message shown to the employee composing the letter, or written
onto the case as a process variable, does not — they are already authorized on exactly that data,
and `"Epistola could not render template 'besluit': field 'bsn' is not a date"` is what makes the
failure fixable. So a downstream message may be **shown or stored on the case**, and must not be
**logged**. Two tests pin that intent (`saysSoWhenTheDocumentIsNoLongerOnTheVariable`,
`epistolaApiFailure_throwsRenderFailed`) — they failed when an audit replaced those messages with a
class name, which is how the boundary was found. A third, `recordsTheRefusalWhereTheProcessCanReadIt`,
went when a refused generation became an incident (ADR 0009, third addendum): an incident's text and
stack trace are logged by the engine, so they carry the plugin's own diagnosis and never Epistola's
message — `aRefusal_raisesAnIncidentAtTheStep_sayingWhatIsMissing` (in
`EpistolaRefusalIncidentIntegrationTest`) pins that side, on the stack trace.

`Failures.describe(Throwable)` (`app.epistola.valtimo.logging`) is the helper for the logging side,
and `LogStatementPersonalDataTest` guards it: it scans the plugin's sources for a log statement that
mentions a subject carrying case data **and** passes `e.getMessage()` or `getResponseBodyAsString()`.
Scanned by shape rather than from a list of approved sites, because a list is the kind of thing that
gets updated to make a build pass. A log about a catalog, a process definition or a bundled changelog
is configuration and keeps its message.

## Valtimo compatibility

This plugin pins a single Valtimo version (the `valtimo` key in `gradle/libs.versions.toml`, with the frontend `@valtimo/*` packages matched), but it is meant to work across a _range_ of Valtimo versions. Which versions each release supports is recorded in [COMPATIBILITY.md](COMPATIBILITY.md); the `update-valtimo` skill (`.claude/skills/update-valtimo/`) drives version bumps and the changelog-impact review.

**Write code that is ideally backward- and forward-compatible with Valtimo.** Aim to keep the plugin working across as wide a range of Valtimo versions as is reasonable, not just the one currently pinned:

- Prefer Valtimo's stable, public APIs over internal/experimental ones; avoid depending on implementation details that may change between minor versions.
- When upgrading Valtimo backend or frontend dependencies, always review the Valtimo changelog/release notes for every version crossed and record the expected impact in the change. Do this even for patch/minor bumps that look mechanical, so initialization, menu, Form.io, PBAC, process-link, and other integration changes are considered before testing.
- Don't gratuitously adopt brand-new Valtimo APIs that would drop backward compatibility unless there's a clear benefit — and when you do, note the raised floor in `COMPATIBILITY.md`.
- Guard against fields/endpoints that may be absent in older or newer Valtimo versions (tolerant parsing, null-safety, feature checks) rather than assuming one exact shape.
- When a change narrows or widens the supported range, update `COMPATIBILITY.md` to record it.

**The plugin never upgrades a library that Valtimo itself declares.** Its version is Valtimo's to
choose, not ours. That covers Valtimo's third-party BOM (`com.ritense.valtimo:valtimo-dependencies`),
the Spring Boot BOM it imports, whatever Valtimo's own modules depend on, and on the frontend
whatever the `@valtimo/*` packages declare. It applies to what the plugin ships, `backend/plugin`
and `frontend/plugin`'s dependencies, and it includes security fixes: a CVE in such a library is
fixed upstream, in Valtimo (report it, see [docs/valtimo-upstream-issues.md](docs/valtimo-upstream-issues.md)),
and reaches installations with the Valtimo release that ships it. Check before bumping anything the
plugin depends on, Renovate's PRs included:

```bash
./gradlew :test-app:backend:dependencyInsight --dependency <group:artifact> --configuration runtimeClasspath
```

A `com.ritense.valtimo:*` module in that output means hands off. The reason is how resolution
works: an unshaded plugin dependency on a library Valtimo also uses becomes the version **Valtimo**
runs, in every host. semver4j showed what that costs: `contract` declares 5.6.0, the plugin's
6.1.0 replaced it, and Valtimo's case-definition query failed. Where the plugin really needs a
different major than Valtimo's, **shade and relocate it** (`shaded(...)` plus a `relocate` in
`backend/plugin/build.gradle.kts`, as for json-schema-validator and semver4j), so Valtimo keeps
its own.

**The test-app may override.** It is our application, not something installers take: its security
floors (`test-app/backend/build.gradle.kts`) and the workspace's pnpm overrides patch the demo
images, and its own pins (the PostgreSQL driver) move freely. A floor there is still a CVE that
Valtimo has to fix for everyone else, so it belongs in an upstream report as well.

## Testing

**All tests and checks must pass before pushing:**

```bash
# Backend plugin tests (unit + slice; fast, no Docker)
./gradlew :backend:plugin:test

# Full end-to-end app tests (boots the real test-app with Testcontainers
# Postgres + Keycloak — Docker required). Plugin-only logic lives in the
# plugin module above; tests that need the whole Valtimo application go here.
# Runs in CI as the "Backend E2E (Testcontainers)" job.
./gradlew :test-app:backend:test

# What CI's "Backend" job actually runs — NOT the same as the two above.
# :test-app:backend:build is where ktlint checks the Kotlin sources, so
# running only :test-app:backend:test will miss style violations that fail CI.
# :backend:plugin:build also runs oldestSupportedServerTest (the mock-server
# integration test against the oldest supported Epistola contract; Docker required).
./gradlew :backend:plugin:build
./gradlew :test-app:backend:build -x test

# Auto-fix Kotlin style (test-app is Kotlin; the plugin module is Java/Spotless)
./gradlew :test-app:backend:ktlintFormat

# Frontend tests (Jest unit tests)
cd frontend/plugin && pnpm test

# Frontend build (must also succeed)
cd frontend/plugin && pnpm build

# Frontend checks (run from project root — all gated in CI)
pnpm format         # auto-fix formatting (oxfmt)
pnpm format:check   # formatting check only (CI gate)
pnpm lint:check     # oxlint (CI gate)
pnpm typecheck      # strict tsc --noEmit on the published library (CI gate)
pnpm headers        # insert EUPL-1.2 license headers on frontend TS sources
pnpm headers:check  # license-header check (CI gate)
```

License headers on the Java backend are applied/gated by Spotless
(`./gradlew :backend:plugin:spotlessApply` / `spotlessCheck`, the latter part of `build`).

## Current State

### Backend

- **Full Epistola API integration** via `app.epistola.contract:client-spring3-restclient` (OpenAPI-generated client)
- **3 plugin actions**: `generate-document`, `check-job-status`, `download-document`
- **Async completion**: `EpistolaResultCollectorRunner` manages one contract `ResultCollector` per active plugin configuration and correlates results via `EpistolaMessageCorrelationService`
- **Catalog sync**: Automatic import of classpath-based catalogs on startup, plus a manual per-catalog force-redeploy from the admin page that bypasses the version-skip and `templateSyncEnabled` gate (`EpistolaCatalogSyncService`). Bundled catalogs are authored at Epistola **catalog wire `schemaVersion` 4** (Suite ≥ 0.26.0; see [COMPATIBILITY.md](COMPATIBILITY.md)); the floor is pinned by `BundledCatalogSchemaVersionTest`/`EpistolaCatalogSyncServiceTest`, and a too-old wire schema surfaces a translated, operator-actionable redeploy error (downstream 4xx → 422, not 502)
- **Document preview**: Preview without creating generation jobs (`PreviewService`)
- **Admin page**: Health checks, plugin usage overview (with dangling catalog/template/variant reference detection), per-config classpath-catalog redeploy, running version + bundled CHANGELOG tab (`EpistolaAdminResource`)
- **Variant selection**: 3 modes — default, explicit variantId, or attribute-based automatic selection
- **Value resolution**: Data mappings are JSONata expressions evaluated with `$doc`, `$pv`, and `$case` context variables
- **Rich text**: Epistola rich-text fields are filled from the case's own format (`plain`, `html`, `markdown`, `prosemirror`, or an installation's `RichTextFormat` bean), see [docs/rich-text.md](docs/rich-text.md)
- **Security (PBAC)**: Three layers, see [Authorization](#authorization) below. User-task endpoints check `OperatonTask:VIEW`, admin endpoints check the custom `EpistolaAdministration:MANAGE` PBAC permission, and configurator endpoints stay HTTP-gated by `ROLE_ADMIN`.
- **Configuration**: Spring Boot auto-configuration with feature toggles (`epistola.enabled`, `epistola.result-collector.enabled`)

### Frontend

- **23 Angular 19 components** including action configurators, data mapping builder, Formio components, and admin page
- **4 services**: Plugin API client, Admin API client, Menu service, Template field utilities
- **Full bilingual translations** (NL/EN) in `epistola.specification.ts`
- **Formio integration**: Custom components for download, preview button, and document preview. The full list of registered Formio components — what each is for, palette visibility, and which are task-bound (read the prefilled `taskInstanceId`) — is in [docs/formio-components.md](docs/formio-components.md). **Keep that index in sync when adding/removing a component**, and apply any change to the task-id mechanism to every task-bound component.

### Plugin Properties

- `baseUrl` (required) — Epistola API base URL
- `apiKey` (required, secret) — API authentication key
- `tenantId` (required) — Epistola tenant slug (3-63 chars, lowercase with hyphens)
- `defaultEnvironmentId` (optional) — Default environment for generation
- `templateSyncEnabled` (optional) — Enable classpath template sync on startup

## Authorization

Three layers of authorization apply to plugin endpoints:

- **User-task endpoints** — `POST /preview` requires only a `taskId` (it also takes the component's `sourceActivityId`). The controller verifies `OperatonTask:VIEW` on the task (`requireTaskViewable`) and then **derives** the process instance and case document from the task itself — `processInstanceId = task.getProcessInstanceId()`, `documentId = task.getProcessInstance().getBusinessKey()` (Valtimo dossier-driven processes carry the case document UUID as the process business key). Because these are never client-supplied, there is no forgery vector and nothing to cross-check; a `taskId` the caller lacks `VIEW` on → 403, missing `taskId` → 400 (`sourceActivityId` is optional — auto-discovered when absent). `GET /documents/download` (query-param shape, replaces the old `/documents/{id}/download` path) follows the same task-derived pattern (`requireTaskViewable`) and additionally resolves the Epistola PDF id and tenant id from named process variables on the caller's task — the wire never carries a raw PDF id, so callers cannot forge access to documents outside their process. The Formio components obtain the active `taskInstanceId` from **server-side form prefill**: the `epistola:taskId` value resolver (`EpistolaTaskValueResolverFactory`) fills a hidden carrier field embedded in each component's schema, which the component reads back (`readPrefilledTaskId`) — works in every task-open flow. Embedding the carrier in the default schema is **not sufficient**: Formio's serializer drops schema equal to the registered default, so each task-bound component is also wrapped in `withPrefilledTaskIdCarrier` to keep the carrier in the saved form (see [docs/formio-components.md](docs/formio-components.md)). Outside a user task context (Formio builder, design mode) the components fail closed.
- **Admin endpoints** — `/admin/**`. Each method calls `requirePermission(EpistolaAdministration, MANAGE)`. The `EpistolaAdministration` resource type is plugin-defined (`app.epistola.valtimo.authorization`), seeded with a default `ROLE_ADMIN` grant via `config/epistola/permission/epistola-admin-default.permission.json` (deployed by Valtimo's `PermissionDeployer` on boot). To restrict admin access more tightly, revoke the default grant and assign `MANAGE` to a specific role.
- **Configurator endpoints** — `/configurations/**`, `/process-variables`, `/variable-suggestions`, `/expression-functions`, `/validate-jsonata`, `/evaluate-mapping`. Gated at the HTTP layer by `ROLE_ADMIN`, which matches Valtimo's own process-link CRUD endpoints. There is no `ProcessLink` PBAC action in Valtimo 13.21, so `ROLE_ADMIN` is the de-facto "process-link author" authority.

BPMN `@PluginAction` methods (`generate-document`, `check-job-status`, `download-document`) execute in the BPMN engine's transactional context with the engine identity, not a user identity, and are out of scope for PBAC. Process-level authorization handles those.

## Interactive training facility (test-app only, soft tenancy)

An opt-in (`training` Spring profile) sandbox: a principal carrying a real Keycloak realm role,
`ROLE_DEMO`, gets a personal cloned "dossier" (document-definition + BPMN process + process-links)
and their own Epistola `PluginConfiguration`, auto-provisioned on first request, with a scoped
admin layer so they can configure it without touching anyone else's. **Soft tenancy, not real
multi-tenancy** — one shared instance/database, isolation purely via per-trainee resource cloning
plus ownership-scoped authorization, not infrastructure partitioning. Off by default; lives
entirely under `test-app/backend/.../training/`, nothing in the shared plugin module depends on
it. See [docs/training-facility.md](docs/training-facility.md) for how provisioning works, the
full authorization model (why trainees carry real `ROLE_ADMIN` and how the backend compensates),
the critical PBAC finding that came out of it, and known gaps.

## Iframe embedding (test-app only, off by default)

The demo frontend can be framed by an allowlisted host page and driven over `postMessage`, mirroring
epistola-suite's own embedding feature so one host can speak a single dialect to both. Lives entirely
in `test-app/frontend/src/app/embedding/`; the published plugin library is untouched. See
[docs/embedding.md](docs/embedding.md) and [ADR 0005](docs/adr/0005-iframe-embedding-bridge.md).

- **Two settings gate two independent things**: `embeddingEnabled` + `embeddingAllowedParentOrigins`
  (`EMBEDDING_ENABLED` / `EMBEDDING_ALLOWED_PARENT_ORIGINS`, or `frontend.embedding.*` in Helm)
  control the CSP `frame-ancestors` allowlist nginx serves **and** whether the Angular bridge starts.
- **Everything fails closed.** The default is `frame-ancestors 'none'` — note this repo previously
  sent _no_ framing header at all, so the container was framable by anyone. An unset flag, an empty
  or invalid allowlist, a wildcard, or the container entrypoint not running each leave `'none'` and
  an inert bridge.
- **Config lives in six places.** Three nginx configs (image `conf/default.conf`, `docker/containers/`,
  the Helm ConfigMap) and five `config.js` copies. Only the image path is env-driven — compose and
  Helm override the container command, so the entrypoint never runs there. A new `window['env']` key
  added only to `config.template.js` does nothing in any real deployment; `epistolaEnabled` was
  broken this exact way for both until this change.
- **`add_header` is scoped to `location /` on purpose**: nginx drops an inherited `add_header` in any
  location that declares its own, and the API-proxy location must keep serving PDFs the app frames
  itself.
- **The host navigates by typed identity, never a URL** — a closed lookup in `embed-resource.ts` with
  format-checked identifiers, dispatched through Valtimo's `Router` so `AuthGuardService` and role
  guards still run. Adding a route to the vocabulary means editing that table and its spec, nothing
  else.
- **Auth while framed turns on one rule**: an IdP can redirect _through_ a frame but cannot render
  _in_ one — framing headers apply only to the document that commits, never to a redirect. Measured:
  authentik's authorize returns a bare 302 carrying `X-Frame-Options: DENY` and the browser follows
  it, so an established session authenticates silently in a frame. Deploy host + app + IdM on one
  registrable domain, with the host page behind the same IdP. Never relax an IdP's framing headers
  to let its login page render in a frame (and with authentik it is not configurable anyway).
- **Embedded logins always use `prompt=none`** (authentik only). It is the only request shape that
  answers with a redirect in both directions — a code when the session is live, `error=login_required`
  when it is not — so the provider never renders and the frame never blanks. When it is refused the
  app raises `auth-required` over the bridge and holds its `APP_INITIALIZER` pending rather than
  redirecting; the host drives a top-level sign-in and replies `retry-auth`. The branch lives in
  `AuthentikOidcService.login()`, the one chokepoint the initializer, route guard and bearer
  interceptor all reach — moving it would both duplicate the logic and reintroduce a redirect loop.
  Keycloak still uses `onLoad: 'login-required'` and keeps the old behaviour (demo only).
- **A popup must never run the code exchange** — only re-establish the provider session cookie. The
  PKCE verifier lives in the frame's `sessionStorage`, which a popup does not share.
- **The `user` message identifies, it does not authenticate**: OIDC `sub` + username only (no email,
  name or roles — guarded by a spec), resolved via Valtimo's `UserProviderService` so it is
  provider-agnostic. It is a `postMessage` from a framed page, so it is a consistency check for the
  host, never an authorization input. Always emitted **after** `ready` (also guarded by a spec — the
  identity replays synchronously and a host listening from `ready` would otherwise miss it).

## Design Decisions

| Decision            | Choice                                                  | Rationale                                                                   |
| ------------------- | ------------------------------------------------------- | --------------------------------------------------------------------------- |
| API Scope           | Generation + Read-only Templates/Environments/Variants  | Plugin is for document generation, not template authoring                   |
| Authentication      | API key in plugin config                                | Simple, stateless, matches typical service integrations                     |
| Async Pattern       | Result collector + message correlation                  | Avoids per-process timers and keeps BPMN simple                             |
| Environment/Variant | Plugin default + action override                        | Sensible defaults with per-action flexibility                               |
| Composite Job Path  | `epistola:job:{tenantId}/{requestId}` single variable   | Avoids scoping issues, enables correlation and polling                      |
| User-task auth      | `OperatonTask:VIEW` via Valtimo PBAC, taskId in request | Reuses Valtimo's task authorization; no plugin-side ACL                     |
| Iframe embedding    | CSP `frame-ancestors` allowlist + postMessage bridge    | Environment-level decision; fails closed (no framing header shipped before) |
| Host-driven nav     | Typed resource identity, never a URL or path            | A raw path lets the host aim the user's session at any route                |
| Admin auth          | Custom `EpistolaAdministration:MANAGE` PBAC permission  | Decouples plugin admin from global `ROLE_ADMIN` if needed                   |

---

## Known Limitations

- **Server version is per connection**: each configuration can point at a different Suite, so the
  server's version and contract come with `/admin/health` (one card per connection, from the
  Suite's system info) and the admin page shows them there. `getVersions()` is about the plugin
  only.

## Test Coverage

### What's tested

- `EpistolaServiceImpl` — Integration test using Epistola contract mock server (Testcontainers + Prism), against both the pinned contract (`test`) and the oldest one a supported Suite serves (`oldestSupportedServerTest`)
- `JsonataMappingService` — JSONata evaluation and custom function bridging
- `FormioFormGenerator` — Form schema generation from template fields
- `EpistolaResultCollectorRunner` — Result collector lifecycle and message delivery
- `EpistolaMessageCorrelationService` — BPMN message correlation
- `PreviewService` — Document preview functionality
- `EpistolaAdminService` — Health checks, usage overview, and process-link reference validation (dangling catalog/template/variant detection)
- `CatalogScanner` — Classpath catalog discovery
- `EpistolaCatalogSyncService` — Catalog import with version tracking, forced single-catalog redeploy, and classpath discovery
- `NormalizeVariantAttributes` — Old vs new format normalization
- `EpistolaServiceImpl` retry/timeout behavior — `EpistolaServiceImplRetryTest` (transient-failure retry on idempotent reads)
- Controllers (`EpistolaPluginResource` was split into focused resources): `EpistolaPluginResourceDocumentDownloadTest` (download), `EpistolaAdminResourceAuthorizationTest`, `EpistolaGenerationResourceAuthorizationTest`, `EpistolaToolingResourceValidateJsonataTest` (authorization + key behaviors)
- `EpistolaPlugin.downloadDocument` — `EpistolaPluginDownloadDocumentTest` (storage-strategy wiring); `EpistolaPlugin.checkJobStatus` — `EpistolaPluginCheckJobStatusTest` (request-id extraction + variable writes); `generateDocument` is exercised via the standalone-engine correlation integration tests (`EpistolaAutoWiringCorrelationIntegrationTest`, `EpistolaParallelCorrelationIntegrationTest`)
- `EpistolaTemplateResource` — `EpistolaTemplateResourceTest` (per-endpoint delegation to `EpistolaService`)
- **Iframe embedding bridge** (test-app, Karma/real Chrome): `embedding-config.spec.ts` (origin
  parsing + fail-closed states), `embed-resource.spec.ts` (the closed navigation vocabulary, both
  directions, plus path-traversal- and prototype-shaped inputs), `embed-bridge.service.spec.ts`
  (origin/source validation, target-origin resolution, never posting to `'*'`),
  `valtimo-embedding.module.spec.ts` (the initializer boots against the real `RouterModule`). The
  container's `frame-ancestors` behaviour was verified against the built image across its configured
  and failure states
- **End-to-end** (`test-app`, Testcontainers, runs in CI): `DownloadDocumentE2ETest` — real app boot, both download storage strategies, async catch-event completion, and the task-scope value resolver; `FormFlowTransitionE2ETest` — walks the Form Flow demo case (open the task, complete both steps, assert the process reached the follow-up task and the submission reached the document)
- `EpistolaContractE2ETest` (`test-app`, Testcontainers, runs in CI) — the only backend E2E test with the **real** `EpistolaService` (the others mock it): the full app against the contract's mock server at the pinned client version, covering configurator reads, a refusal's problem details as Java collections, the health check, the admin endpoints, catalog redeploy, and a configuration plus process links saved through Valtimo's REST API that generate, check and download a letter. The process ends in a receive task, not a user task: Valtimo's task listener needs a case, which this process has none of
- `FormFlowDemoConfigurationTest` — shape of the Form Flow demo fixtures, including the invariant that the preview variant differs from the preview-free baseline **only** by the preview component and generates after (not between) the user tasks
- **Playwright E2E suites** — plugin-configuration, generate-document, check-job-status,
  download-document, form-flow-transition, letter-composer (×2), letter-composer-adhoc,
  permit-correct-case (a refused letter fixed by correcting the case),
  letter-composer-preview-panel (pop out, drag, dock and pause the preview inside a real dialog),
  preview-popout (the document preview and the generated letter pop out of real forms),
  preview-window (the letter in a browser window of its own, closed with the dialog),
  preview-window-csp (form and window obey a page's object-src alike). They run
  **nightly and on demand** (`.github/workflows/e2e-ui.yml`, `gh workflow run "E2E (browser)"`),
  not in PR CI: they need Postgres, Keycloak, Epistola, the backend and the Angular dev server, so
  they are far slower than a PR check should be. Run them before a release — they are where the
  Form.io and Valtimo integration defects actually surface.

### Driving the test-app by hand

Endpoint shapes that are easy to guess wrong when scripting the running test-app (get a token from
Keycloak on 8081 with `client_id=valtimo-console`, `grant_type=password`, `admin`/`admin`):

| Action             | Call                                                                                                                                                                                  |
| ------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Start a case       | `POST /api/v1/process-document/operation/new-document-and-start-process` — the nested `request` object keys the document definition as **`definition`**, not `documentDefinitionName` |
| List tasks         | `GET /api/v1/task?filter=all` (filter client-side by `processInstanceId`)                                                                                                             |
| Open a task's link | `GET /api/v2/process-link/task/{taskId}` — **v2**; returns `properties.formFlowInstanceId` for form-flow links                                                                        |
| Complete a step    | `POST /api/v1/form-flow/instance/{flowId}/step/instance/{stepInstanceId}`                                                                                                             |

The complete-step **body is the submission data itself**, not wrapped in a `submissionData` envelope.
Valtimo filters the posted object down to the step form's input fields, so a wrapper key is silently
dropped and the step stores `{}` — the flow still advances, which makes this easy to miss when scripting.

`PreviewRequest` (`POST /preview`) takes one override field, `inputOverrides`: the `{doc, pv}`
overlay applied **before** the JSONata mapping — this is what the preview component sends via its
`overrideMapping`. There is no way to override template fields after the mapping.

### Writing Valtimo browser E2E

Two traps that make a Playwright assertion pass against a genuinely broken flow. Both were found by
deliberately reverting a fix and re-running — worth doing for any new UI assertion here:

- **`getByText(...)` matches hidden markup.** Valtimo renders task names into elements that are not
  visible, so a `toBeVisible()` check on a task name can go green while the task never ran. Assert on
  the page's visible text (`body.innerText`) and on a distinguishing row such as `Vervolgtaak Open`.
- **Completion leaves the finished task on screen**, as part of Valtimo's success toast. The _absence_
  of the previous task's name is therefore not a usable signal that the flow advanced.

**PDFs need the full Chromium build.** The suite runs `channel: 'chromium'` (the full build in its
new headless mode) because Playwright's lightweight headless shell has no PDF viewer: it never loads
a preview's `<object>`, so no letter renders and no `object-src` policy is ever checked — a test of
either passes for the wrong reason (`navigator.pdfViewerEnabled` tells which you have). Two things
follow from a real viewer:

- **A click right after a scroll can land in the PDF.** The viewer is a frame of its own whose place
  on screen catches up a moment after a scroll; Playwright scrolls and clicks in the same instant, so
  a submit button below a composer's preview gets no click at all. Use `clickSettled`
  (`e2e/pages/settled-click.ts`) for such a control. A person does not click that fast; it is not a
  product bug.
- **A PDF keeps pointer events to itself**, so a click "on the letter" never reaches the component
  around it. The preview frame turns its PDF's pointer events off where a click must reach the frame
  (dragging, and behind a dialog).

A page's Content-Security-Policy in a test goes in as a `<meta>` in `<head>` before the app's scripts
(`preview-window-csp.spec.ts`): Valtimo's page arrives by a redirect from Keycloak, which a route does
not intercept, so a header added there never reaches it.

An Angular dev build also emits console noise unrelated to the app under test (`NG0100`, a
`toLowerCase` TypeError present on every Valtimo case list, Keycloak account CORS). Filter those with
an explicit, commented allowlist rather than by loosening the assertion.

### Gaps (tracked as future work)

- `EpistolaPlugin.generateDocument` orchestration is covered only via integration paths, not an isolated unit test
- Full multi-node result collector behavior depends on Epistola contract/server integration tests
- Frontend `.spec.ts` unit tests — partial coverage (Playwright E2E covers the main flows)
- Playwright UI E2E runs nightly and on demand, not on pull requests — a change to a Form.io component or a task flow is worth a manual `gh workflow run` before merging
- **The browser suites are green, and three of them only became real in the process.** Wiring up
  `E2E (browser)` showed 10 of 18 failing, and they failed the same way on a developer machine, so
  it was rot rather than anything environmental. Two causes, worth knowing before touching them:
  Valtimo's form labels are **not associated with their controls** (Carbon's `cds-label` points its
  `for` at itself, and the input is a sibling further up in `div.v-input-container`), so
  `getByLabel` resolves to nothing on any Valtimo admin form — fields are reached via
  `PluginManagementPage.field()`. And the plugin-screen wizard is fully mounted from page load, so
  presence proves nothing and bare text matches are ambiguous.
  `check-job-status`, `download-document` and `generate-document` were placeholders that navigated
  to `/plugins` and asserted a URL under names promising they checked the configurators; they now
  open real links through `ProcessLinkPage`, which addresses activities by their BPMN
  `data-element-id`. The action configurators render **only** on `/process-links`, so that page
  object is the way to reach them.
