# Valtimo Epistola Plugin

[![CI](https://github.com/epistola-app/valtimo-epistola-plugin/actions/workflows/ci.yml/badge.svg)](https://github.com/epistola-app/valtimo-epistola-plugin/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/app.epistola.valtimo/epistola-plugin?label=Maven%20Central)](https://central.sonatype.com/artifact/app.epistola.valtimo/epistola-plugin)
[![npm](https://img.shields.io/npm/v/@epistola.app/valtimo-plugin?label=npm)](https://www.npmjs.com/package/@epistola.app/valtimo-plugin)
[![License: EUPL-1.2](https://img.shields.io/badge/License-EUPL_1.2-blue.svg)](https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12)

Epistola document generation plugin for Valtimo.

## Compatibility

See [COMPATIBILITY.md](COMPATIBILITY.md) for which Valtimo platform versions each plugin release is tested against and expected to be compatible with. The current release targets the Valtimo 13.x line.

Upgrading an installation from 0.x? Follow [Upgrading from 0.x to 1.0](docs/upgrading-from-0.x.md).

The generate-document action has its own persisted configuration-version lifecycle. See [Generate-document action versioning](docs/generate-document-action-versioning.md) for v0 compatibility, v1 semantics, editor upgrades, and deprecation policy.

## Installation

### Backend

Add the plugin dependency to your Valtimo application's `build.gradle.kts`:

```kotlin
dependencies {
    implementation("app.epistola.valtimo:epistola-plugin:<version>")
}
```

Releases are published to [Maven Central](https://central.sonatype.com/artifact/app.epistola.valtimo/epistola-plugin). Use the current Maven Central version shown in the badge above; the [Maven metadata](https://repo1.maven.org/maven2/app/epistola/valtimo/epistola-plugin/maven-metadata.xml) is authoritative if the search index lags behind.

A pre-release (alpha, beta, release candidate) is not on Maven Central: its backend is on GitHub Packages, which needs a GitHub token with `read:packages`, also for public packages. It can depend on an Epistola contract client that is not on Maven Central yet, so add Epistola's own registry too. That registry, `packages.epistola.app`, has every contract release and pre-release from the moment it is released, needs no token, and is also where to look when Maven Central has not caught up with a release:

```kotlin
repositories {
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/epistola-app/valtimo-epistola-plugin")
        credentials {
            username = providers.gradleProperty("gpr.user").get()
            password = providers.gradleProperty("gpr.key").get()
        }
    }
    maven {
        url = uri("https://packages.epistola.app/maven")
        content { includeGroup("app.epistola.contract") }
    }
}
```

Everything on `packages.epistola.app` is signed with Epistola's key, `9ADB 8729 8F6C A9AD E75F C335 2B9D 7373 4210 2D96`, which also signs the contract on Maven Central. This repository's build accepts a contract artifact only with that signature (`gradle/verification-metadata.xml`); see [CONTRIBUTING.md](CONTRIBUTING.md#signatures-of-epistola-contract) to do the same.

Its frontend is on npm as usual, under the pre-release's dist-tag (`npm install @epistola.app/valtimo-plugin@beta`).

The plugin auto-configures itself via Spring Boot. Set `epistola.enabled=false` to disable globally — see [Required configuration](#required-configuration) for the full property tree.

The plugin needs to know where to reach the Epistola server (see [Running the Epistola server](#running-the-epistola-server) for how to start one):

```yaml
# application.yml — equivalent to setting EPISTOLA_BASE_URL in the environment
epistola:
  base-url: http://localhost:4000/api
```

### Frontend

Install the plugin:

```bash
npm install @epistola.app/valtimo-plugin
# or
pnpm add @epistola.app/valtimo-plugin
```

The frontend package declares Angular, Valtimo, Form.io, Carbon, RxJS, and `monaco-editor` as peer dependencies. The host application must provide these packages so Angular services, Valtimo's menu/tag services, and Form.io's component registry each have one runtime instance. Package managers may install peers automatically, but strict pnpm consumers should declare the peers directly; use the versions reported by `pnpm peers check`.

**angular.json** — serve Monaco's bundle from `assets/monaco-editor` by adding this entry to your build configuration's `assets` array:

```json
{ "glob": "**/*", "input": "node_modules/monaco-editor", "output": "assets/monaco-editor" }
```

> Users starting from [`gzac-frontend-template`](https://github.com/generiekzaakafhandelcomponent/gzac-frontend-template) v/13+ already have this entry — no action needed.

**App module** — register the plugin module and wire its plugin specification into Valtimo's `PLUGINS_TOKEN`:

```typescript
import { EpistolaPluginModule, epistolaPluginSpecification } from "@epistola.app/valtimo-plugin";
import { PLUGINS_TOKEN } from "@valtimo/plugin";

@NgModule({
  imports: [EpistolaPluginModule],
  providers: [
    {
      provide: PLUGINS_TOKEN,
      useValue: [
        // …other plugin specifications…
        epistolaPluginSpecification,
      ],
    },
  ],
})
export class AppModule {}
```

The plain `EpistolaPluginModule` and `EpistolaPluginModule.forRoot()` are equivalent — the providers (menu service and the Formio component registrations) live on the module itself, so the Valtimo Configurator's plain `imports: [EpistolaPluginModule]` works the same way. If you prefer the explicit `forRoot()` form (matching how some other Valtimo plugins are documented), it is still supported:

```typescript
@NgModule({
  imports: [EpistolaPluginModule.forRoot()],
  // …
})
export class AppModule {}
```

> **Import at the application root only.** The module uses an idempotent environment initializer to register the menu extension and Form.io components before Valtimo initializes them. A lazy or feature module should consume the exported components through the root import rather than import `EpistolaPluginModule` again.

The initializer uses Valtimo's public extension points:

- `MenuService.registerAppendMenuItemsFunction()` adds the Epistola entry without mutating Valtimo configuration or forcing a reload.
- `registerCustomFormioComponent()` owns custom-tag and Angular custom-element registration.
- `createCustomFormioComponent()` supplies Valtimo's Form.io bridge class. Epistola subclasses that bridge only where task context or live preview behavior is required, then registers the subclass through Form.io's `Components.setComponent()`.

## Required configuration

There are two configuration layers — application-wide settings (in `application.yml`) and per-instance settings (created in the Valtimo console under **Admin → Plugins → Epistola Document Suite**).

### Per-instance plugin properties

Filled in via the Valtimo console form when creating an Epistola plugin configuration.

| Property               | Type    | Required | Secret | Description                                                                                                                                                    |
| ---------------------- | ------- | -------- | ------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `baseUrl`              | string  | yes      | no     | Base URL of the Epistola API, e.g. `http://localhost:4000/api` for a local Docker run.                                                                         |
| `apiKey`               | string  | yes      | yes    | API key minted in the Epistola server's UI under **Settings → API Keys**.                                                                                      |
| `tenantId`             | string  | yes      | no     | Tenant slug in Epistola — 3–63 characters, lowercase alphanumeric with hyphens.                                                                                |
| `defaultEnvironmentId` | string  | no       | no     | Default environment slug for document generation, 3–30 chars. Can be overridden per action at process-time.                                                    |
| `templateSyncEnabled`  | boolean | no       | no     | When `true`, the plugin automatically syncs catalogs from the classpath on startup — see [Catalog auto-deployment](#catalog-auto-deployment). Default `false`. |

> **First-time setup against the demo Epistola server** (`SPRING_PROFILES_ACTIVE=demo,localauth`): the demo profile seeds tenant `demo` with a deterministic API key. See [`test-app/backend/src/main/resources/config/app.pluginconfig.json`](test-app/backend/src/main/resources/config/app.pluginconfig.json) for the exact values shipped with the demo image.

### Application-wide settings

Configure under `epistola:` in `application.yml`:

```yaml
epistola:
  enabled: true # disable the plugin entirely (default: true)
  base-url: ${EPISTOLA_BASE_URL} # fallback baseUrl, also used by classpath-deployed plugin configs
  result-collector:
    enabled: true # collect async generation results automatically (default: true)
    batch-size: 100 # max results per collect call (default: 100)
    min-interval-ms: 1000 # lower bound when results are flowing (default: 1000)
    max-interval-ms: 30000 # upper bound when idle (default: 30000)
    reconcile-interval-ms: 60000 # check plugin config drift (default: 60000)
    kick-interval-ms: 3000 # wake idle collector after submit (default: 3000)
    backoff-multiplier: 3.0 # idle backoff multiplier (default: 3.0)
  version-check:
    enabled: true # check public release metadata for newer plugin versions (default: true)
    well-known-url: https://epistola.app/.well-known/epistola/releases.json
    product-key: valtimo-epistola-plugin
    cron: "0 0 5 * * *" # daily refresh boundary (default: 05:00 UTC)
    zone: UTC
    max-jitter: 1h # random delay after the cron boundary (default: 1h)
    # Optional stable id for this Valtimo installation. When omitted, the plugin sends a one-way
    # hash derived from this Valtimo database's first Liquibase changelog execution timestamp.
    valtimo-installation-id:
```

Source of truth: `app.epistola.valtimo.config.EpistolaProperties`.

> When setting `epistola.enabled=false`, first remove any existing Epistola plugin configurations and process links from the Valtimo database. Otherwise stored references remain in the database and surface stale entries that fail on every API call if the plugin is re-enabled later.

### Version check

The backend checks public release metadata for the Epistola Valtimo plugin by default. The Epistola admin page shows the running plugin version and warns when a newer version is available, when the current version is no longer supported, or when support is ending soon. If the check is disabled with `epistola.version-check.enabled=false` (as an environment variable: `EPISTOLA_VERSIONCHECK_ENABLED=false`), the plugin makes no request at all and the admin page explicitly notes that version checking is disabled.

Epistola decides whether a version is supported, not the plugin. The release metadata lists every release line (`major.minor`) with its status (`supported`, `ending` or `ended`), and the plugin looks up the line it runs: "support ending" means its line has an end date, shown on the page, and "unsupported" that the date has passed. So a change to the support policy needs no plugin upgrade. On a supported line the plugin offers its own line's newest patch first, then the newest release; on a line that is ending or has ended it offers the newest release, since the line's patch would not keep it supported. A status it does not know, a build of a line that is not released yet, or metadata more than seven days old (or not saying when it was generated) says nothing about support; for metadata that is old or undated the page says so. The rules and their test cases are published at `https://epistola.app/releases.schema.json` and `https://epistola.app/releases.conformance.json`; metadata without lines falls back to the older minimum-version check, which is the only place `epistola.version-check.deprecation-warning-window` still applies.

The check reads `epistola.version-check.well-known-url` (default `https://epistola.app/.well-known/epistola/releases.json`) and compares the running build against the `valtimo-epistola-plugin` product entry. The request sends:

- `User-Agent: valtimo-epistola-plugin/<current-version>`
- `X-Epistola-Valtimo-Plugin-Version: <current-version>`
- `X-Epistola-Valtimo-Installation-Id: <id>` when an id can be resolved

Valtimo 13 does not expose a public stable installation id service. For the installation header, configure `epistola.version-check.valtimo-installation-id` if your deployment platform already has a stable id. If it is omitted, the plugin derives a Valtimo-database fingerprint by reading the first Liquibase `databasechangelog.dateexecuted` timestamp and sending a SHA-256 hash derived from that value. Raw database timestamps, tenant ids, API keys, case data, plugin configuration ids, and Epistola server details are not sent. If the Liquibase changelog timestamp cannot be resolved, the installation id header is omitted.

The check result is cached in memory per backend node. The daily refresh uses `epistola.version-check.cron` (default `0 0 5 * * *`, UTC) as a boundary and then waits a random per-node delay up to `epistola.version-check.max-jitter` (default `1h`), so scheduled checks happen somewhere between 05:00 and 06:00 UTC by default. In a multi-node Valtimo deployment there is no shared cluster lock: every node keeps its own cache and performs its own jittered daily refresh, plus an initial fetch if its admin page is opened before that node has a cached status. A transient fetch failure keeps any previous useful status visible while marking release metadata unavailable.

### Disabling the plugin per environment

A common deployment shape is to enable Epistola on test but keep it dark on production while shipping a single frontend artifact. Two flags control this:

| Flag                                 | Layer    | Default | Effect when `false`                                                                                                                                                                          |
| ------------------------------------ | -------- | ------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `epistola.enabled` (Spring property) | Backend  | `true`  | Auto-configuration short-circuits — no beans, REST resources, result collector, or Epistola API endpoints registered.                                                                        |
| `EPISTOLA_ENABLED` (container env)   | Frontend | `true`  | The plugin hides its frontend surfaces — no menu, route, plugin picker entry, or process-link action types.                                                                                  |
| `EPISTOLA_FEATURES` (container env)  | Frontend | all on  | Switches optional parts off one at a time: `"-composer"` keeps the plugin but never registers the letter composer's Form.io components. Space-separated, `+name`/`-name`, several per value. |
| `epistola.composer.enabled` (Spring) | Backend  | `true`  | No letter-composer beans or endpoints. Pair it with `-composer` above, or the palette offers a composer the backend cannot serve.                                                            |

Set both `false` per environment for a fully invisible plugin. The frontend flag is read at runtime from `window['env']['epistolaEnabled']`, populated by `envsubst` against `assets/config.template.js` at container start (the standard Valtimo runtime-config pattern). Same image, different env vars per environment.

Host app wiring does not change for optional loading. Keep `EpistolaPluginModule` (or `EpistolaPluginModule.forRoot()`) in `imports` and keep `epistolaPluginSpecification` in the normal `PLUGINS_TOKEN` array, as shown in the setup snippet above. The plugin library reads the flag at runtime and hides its own surfaces when disabled.

When the flag is `false`, the plugin's frontend surfaces stay hidden — no admin menu entry, no admin page, no plugin configuration picker entry, and no process-link action types appear.

The default-true semantics (any value other than literal `false` / `'false'` is enabled) match the backend's `matchIfMissing = true` behaviour, so deployments that never set the env var keep the plugin enabled.

**`assets/config.template.js`** — append the placeholder so the entrypoint's `envsubst` pass picks it up:

```js
window["env"]["epistolaEnabled"] = "${EPISTOLA_ENABLED}";
```

The plugin module's JS still ships in the bundle (price of one-build-many-envs); it is just never activated when disabled.

## Catalog auto-deployment

When a plugin configuration has `templateSyncEnabled: true`, the plugin scans the classpath for Epistola catalogs on `ApplicationReadyEvent` and pushes them to the Epistola server. Idempotent and version-tracked — repeated startups are no-ops unless `release.version` in `catalog.json` changes.

### Layout on the classpath

```
src/main/resources/config/epistola/catalogs/
  ├── municipality-demo/
  │   ├── catalog.json              # required — declares slug, release version, templates
  │   └── resources/
  │       └── template/
  │           ├── besluit-bezwaar.json
  │           ├── voorwaarden-bijlage.json
  │           └── …
  └── another-catalog/
      └── …
```

Each `catalog.json` must include at minimum a `catalog.slug` and a `release.version` — the slug is the catalog's identity in Epistola, the version drives the redeploy decision.

### Worked example

The `:test-app:backend` module ships a complete `municipality-demo` catalog with eight Dutch municipal templates — see [`test-app/backend/src/main/resources/config/epistola/catalogs/municipality-demo/`](test-app/backend/src/main/resources/config/epistola/catalogs/municipality-demo/). It's enabled via [`test-app/backend/src/main/resources/config/app.pluginconfig.json`](test-app/backend/src/main/resources/config/app.pluginconfig.json) (`templateSyncEnabled: true`). Replicate that structure in your own Valtimo backend to ship templates alongside your application code.

Implementation: `app.epistola.valtimo.deploy.EpistolaCatalogSyncTrigger` + `CatalogScanner` (classpath glob `classpath*:config/epistola/catalogs/*/catalog.json`).

## Authorization

The plugin enforces three layers of authorization on its REST endpoints:

- **User-task endpoints** (`/preview`, `/documents/download`) require `OperatonTask:VIEW` on the supplied `taskId`. Process and case context are derived from that authorized task.
- **Admin endpoints** (`/admin/**`) require `EpistolaAdministration:MANAGE`. The plugin ships a default grant of this permission to `ROLE_ADMIN` via [`epistola-admin-default.permission.json`](backend/plugin/src/main/resources/config/epistola/permission/epistola-admin-default.permission.json) — override it in your application to assign the action to a different role.
- **Configurator endpoints** (process-link configuration UI) are gated at the HTTP layer by `ROLE_ADMIN`, mirroring Valtimo's own process-link CRUD.

See [docs/authorization.md](docs/authorization.md) for the full endpoint matrix and override examples, and [docs/document-component.md](docs/document-component.md) for the matching frontend (`epistola-document`) component reference.

## Frontend Formio components

| Component                   | When to use                                                     | Reference                                                |
| --------------------------- | --------------------------------------------------------------- | -------------------------------------------------------- |
| `epistola-document`         | Render or download a PDF that has **already been generated**.   | [docs/document-component.md](docs/document-component.md) |
| `epistola-document-preview` | Live preview of a document **before generation** (form-driven). | [docs/document-preview.md](docs/document-preview.md)     |

Using these inside a multi-step Valtimo Form Flow has its own rules — where to put the preview, where
to generate, and how to read a field from an earlier step: see
[docs/form-flows.md](docs/form-flows.md).

## Embedding the demo app

The demo frontend (`test-app/frontend`) can be embedded in an `<iframe>` on a trusted host page and
driven from it via `postMessage` — the host navigates by typed resource identity, and the app reports
every navigation back. Off by default: nothing is framable and no bridge runs until an origin
allowlist is configured. See [docs/embedding.md](docs/embedding.md) and
[ADR 0005](docs/adr/0005-iframe-embedding-bridge.md).

This is test-app plumbing only — it is not part of the published plugin artifact.

## Project Structure

```
├── backend/           # Kotlin backend plugin
├── frontend/plugin/   # Angular frontend plugin
├── test-app/          # Test application for development
└── docs/              # Documentation
```

## Development

### Prerequisites

- [mise](https://mise.jdx.dev/getting-started.html)
- Java 21, Node.js 24.18.0, Gradle 9.2.0, and pnpm 11.15.1 are managed by [`.mise.toml`](.mise.toml)

### Setup

```bash
pnpm install
```

### Running the test application

```bash
# Build the plugin and start the test app
pnpm dev
```

Or separately:

```bash
# Build the plugin first
pnpm build:plugin

# Start the test app
pnpm start
```

### Developing the frontend plugin

When making changes to the frontend plugin (`frontend/plugin/`), you need to rebuild for changes to take effect in the test app.

The test app injects only `@epistola.app/valtimo-plugin` as a workspace package. All runtime peers resolve from the host. Run `pnpm singletons:check` after dependency changes to verify that the host, Valtimo, and the injected plugin resolve the same Angular, Valtimo, Form.io, Carbon, and RxJS instances.

**Option 1: Manual rebuild**

After making changes, rebuild and reinstall:

```bash
pnpm build:plugin && pnpm install
```

Then refresh your browser.

**Option 2: Watch mode (two terminals)**

```bash
# Terminal 1: Watch plugin changes
pnpm watch:plugin

# Terminal 2: Run dev server
pnpm start
```

> **Note:** The Angular dev server does not automatically detect changes to the rebuilt plugin due to how `file:` dependencies work with symlinks. After ng-packagr rebuilds, you may need to run `pnpm install` or restart the dev server for changes to appear.

### Building for production

```bash
pnpm build
```

## Running the Epistola server

The plugin connects to a running Epistola backend. There are three ways to provide one.

### Option A — Docker only, no clone (simplest)

The Epistola server is published as `ghcr.io/epistola-app/epistola-suite:2.0.0-demo` and needs a Postgres alongside it. (Use a `-demo` tag: since Suite 1.3.0 demo mode ships only in that image, and the plain one refuses to start with the `demo` profile. Plugin 1.x needs a Suite 2.x, so pick a 2.x tag rather than `latest-demo`; see [COMPATIBILITY.md](COMPATIBILITY.md).) A self-contained `docker run` flow:

```bash
docker network create epistola-net

docker run -d --name epistola-pg --network epistola-net \
  -e POSTGRES_USER=epistola -e POSTGRES_PASSWORD=epistola -e POSTGRES_DB=epistola_suite \
  postgres:16-alpine

docker run -d --name epistola-server --network epistola-net \
  -p 4000:4000 \
  -e SPRING_PROFILES_ACTIVE=demo,localauth \
  -e LOCAL_AUTH_ADMIN_PASSWORD=local-dev-admin \
  -e LOCAL_AUTH_USER_PASSWORD=local-dev-user \
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://epistola-pg:5432/epistola_suite \
  -e SPRING_DATASOURCE_USERNAME=epistola \
  -e SPRING_DATASOURCE_PASSWORD=epistola \
  ghcr.io/epistola-app/epistola-suite:2.0.0-demo
```

Epistola UI: <http://localhost:4000>. Set the plugin's `baseUrl` to `http://localhost:4000/api`.

### Option B — Compose (this repo)

If you've cloned this repo, [`docker/docker-compose.yml`](docker/docker-compose.yml) orchestrates the full stack via profiles:

| Profile      | What it adds                                               | When to use                                                             |
| ------------ | ---------------------------------------------------------- | ----------------------------------------------------------------------- |
| `server`     | Postgres + Keycloak + Epistola server                      | Running Valtimo locally from source against a real Epistola             |
| `authentik`  | Local Authentik server + worker on Postgres and Redis      | Testing Valtimo's Authentik/OIDC mode from source                       |
| `mock`       | Postgres + Keycloak + Epistola mock-server (contract-only) | Offline / CI — exercises the plugin without a real Epistola             |
| `containers` | Adds pre-built Valtimo demo backend + frontend             | End-to-end demo without building your own Valtimo                       |
| `reset`      | One-shot DB reset utility                                  | Testing the CronJob/data flows in [Demo Environment](#demo-environment) |

Common combos:

```bash
# End-to-end demo (Valtimo at :4200, Epistola at :4000):
docker compose -f docker/docker-compose.yml --profile server --profile containers up -d

# Just the Epistola side, then run your own Valtimo locally:
docker compose -f docker/docker-compose.yml --profile server up -d

# Epistola plus local Authentik for source-mode OIDC testing:
docker compose -f docker/docker-compose.yml --profile server --profile authentik up -d
```

The `containers` profile runs the published demo images, `1.0.4` by default. Those are amd64 only,
so on Apple silicon they run emulated and the backend takes several minutes to boot. Releases after
1.0.4 are also published for arm64; run one natively with:

```bash
VALTIMO_DEMO_PLATFORM=linux/arm64 \
VALTIMO_DEMO_BACKEND_IMAGE=ghcr.io/epistola-app/valtimo/demo-backend:<version> \
VALTIMO_DEMO_FRONTEND_IMAGE=ghcr.io/epistola-app/valtimo/demo-frontend:<version> \
docker compose -f docker/docker-compose.yml --profile server --profile containers up -d
```

The same variables take an image you built yourself.

Run the test-app against the docker stack (build the plugin first so the test-app/frontend picks it up):

```bash
./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev'
pnpm build:plugin
pnpm start
```

To run Valtimo locally while using the shared Epistola demo server instead of a local Epistola container, start only the local Postgres/Keycloak dependencies and add the `demo-remote` backend profile:

```bash
docker compose -f docker/docker-compose.yml up -d ved-postgres ved-keycloak
./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev,demo-remote'
pnpm build:plugin
pnpm start
```

Open <http://localhost:4200> (Valtimo). With the local Epistola profile, Epistola runs at
<http://localhost:4000>; with `demo-remote`, it uses <https://demo.epistola.app>.

#### Keycloak SSO between Valtimo and Epistola

Both Valtimo and Epistola share the `valtimo` realm. The compose setup handles the split-horizon problem (browsers reach Keycloak at `localhost:8081`, containers reach it at `keycloak:8080`) using:

- **`KC_HOSTNAME`** = `http://localhost:8081` — keeps JWT `iss` claims consistent.
- **`KC_HOSTNAME_BACKCHANNEL_DYNAMIC`** = `true` — allows containers to reach Keycloak on the internal hostname.
- **`EPISTOLA_AUTH_OIDC_BACKCHANNELBASEURL`** = `http://keycloak:8080` — Epistola uses this for server-to-server OIDC calls (token, JWK, userinfo).
- **`ved-valtimo-backend-net`** (`containers` profile) — the Valtimo backend has no separate backchannel setting: it discovers its issuer and derives the Keycloak admin client's URL from it, so it must reach Keycloak at `localhost:8081` itself. This forwarder owns the backend's network namespace and forwards its `localhost:8081` to Keycloak (and `localhost:9000` to Authentik).

#### Authentik OIDC mode

The demo can also use an external Authentik OAuth2/OIDC provider for Valtimo login. Keycloak remains the default; Authentik mode is selected by the frontend runtime config and the backend `authentik` Spring profile.

For local source-mode testing, start the `authentik` Compose profile. The profile provisions Authentik with a `Valtimo Demo` OAuth2/OIDC application, a public `valtimo-console` client, Keycloak-shaped role claims, and demo users.

```bash
docker compose -f docker/docker-compose.yml --profile server --profile authentik up -d
./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev,authentik'
```

If your local `ved_postgres_data` volume was created before the `authentik` database was added, recreate it once with `docker compose -f docker/docker-compose.yml down -v` and start the stack again.

Build the plugin and start the frontend with the Authentik dev configuration:

```bash
pnpm build:plugin
pnpm start:authentik
```

Open <http://localhost:4200>. The Authentik frontend configuration is selected by the Angular dev-server configuration, not by a URL query parameter. It loads `test-app/frontend/src/assets/config.authentik.js`, which fills the Compose issuer, client id, callback URL, logout URL, and scopes. The default `pnpm start` remains Keycloak mode and loads `assets/config.js`.

If you tested an earlier version of this branch with `?authProvider=authentik`, clear the old browser override once:

```js
localStorage.removeItem("valtimo.authProvider");
sessionStorage.clear();
```

Use these provisioned Authentik users for Valtimo login:

| User                | Password | Roles                     |
| ------------------- | -------- | ------------------------- |
| `admin@demo.local`  | `admin`  | `ROLE_USER`, `ROLE_ADMIN` |
| `viewer@demo.local` | `viewer` | `ROLE_USER`               |

The Authentik bootstrap admin remains `akadmin` with password `admin`.

For the pre-built container demo, Keycloak remains the default:

```bash
docker compose -f docker/docker-compose.yml --profile server --profile containers up -d
```

To run the same container demo against Authentik, use the Authentik Compose env file. It switches the backend Spring profiles/OIDC URLs and mounts the Authentik frontend runtime config:

```bash
docker compose -f docker/docker-compose.yml \
  --env-file docker/containers/authentik.env \
  --profile server \
  --profile authentik \
  --profile containers \
  up -d
```

The local Authentik blueprint already configures the Valtimo provider with redirect URI `http://localhost:4200/auth/callback` for local Compose. Tokens include `email`, `preferred_username`, and Keycloak-compatible role claims: `realm_access.roles` and `resource_access.valtimo-console.roles`, containing values such as `ROLE_USER` and `ROLE_ADMIN`.

This mode covers OIDC login and JWT authorization. User creation, profile edits, password changes, and other Keycloak Admin API-backed user-management features are intentionally delegated to Authentik and are not implemented in Valtimo.

### Option C — Bring your own

Run the Epistola server somewhere reachable and set `baseUrl` accordingly. The plugin doesn't care how it's hosted.

### Ports

| Service                             | URL                                                                                                                 |
| ----------------------------------- | ------------------------------------------------------------------------------------------------------------------- |
| Epistola server (`server` profile)  | <http://localhost:4000>                                                                                             |
| Epistola mock (`mock` profile)      | <http://localhost:4010> (mock listens on 4010 internally — kept distinct so it's never confused with a real server) |
| Keycloak                            | <http://localhost:8081>                                                                                             |
| Valtimo (with `containers` profile) | <http://localhost:4200>                                                                                             |

### Default credentials

- **Valtimo / Keycloak:** `admin/admin`, `user/user`
- **Epistola server demo users:** `reader@demo/reader`, `editor@demo/editor`, `generator@demo/generator`, `manager@demo/manager`, `admin@demo/admin` (full access)
- **Plugin → Epistola API key (demo profile):** tenant `demo` with the deterministic key in [`test-app/backend/src/main/resources/config/app.pluginconfig.json`](test-app/backend/src/main/resources/config/app.pluginconfig.json)

## Kubernetes Deployment

See [charts/valtimo-demo/README.md](charts/valtimo-demo/README.md) for Helm
chart documentation including Keycloak SSO, standalone mode, and production
deployment examples.

## Demo Environment

### Database Reset

The test-app includes a database reset endpoint for demo/development environments. This is useful when the application is deployed on Kubernetes and you need to restore the database to a clean state.

```
POST /api/v1/test/reset
```

**Requires:** Authentication (any authenticated user via Valtimo's default security)

**What it does:**

1. Drops the `public` schema (`DROP SCHEMA public CASCADE`)
2. Recreates the `public` schema with proper grants
3. Returns `202 Accepted`
4. Shuts down the JVM after a 1-second delay (so the HTTP response completes)

**On Kubernetes**, the pod restarts automatically after `System.exit(0)`. Other replicas will fail on their next database call, causing liveness probes to fail and triggering restarts. On startup, Valtimo and Operaton recreate all tables, and case definitions, BPMN processes, and plugin configurations are redeployed from `config/`.

**Example:**

```bash
# Get a token from Keycloak
TOKEN=$(curl -s -X POST 'http://localhost:8081/realms/valtimo/protocol/openid-connect/token' \
  -d 'grant_type=password&client_id=valtimo-console&username=admin&password=admin' \
  | jq -r '.access_token')

# Reset the database
curl -X POST http://localhost:8080/api/v1/test/reset \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json"
```

### Public Demo Authentication

Public internet demos now require each visitor to register their own Keycloak
account. Registrations are open (email + password) and every new account is
added to the `valtimo-users` group which grants the `ROLE_USER` realm role.
After signing in, users can enroll a hardware/software passkey from their
Keycloak account profile and subsequently log in with "Use passkey".

- `publicUrls.*` Helm values describe the externally reachable URLs so redirect
  URIs and Keycloak hostnames remain correct in any cluster/ingress setup.
- A secure Keycloak admin password is generated automatically (unless
  overridden) and stored in the backend secret. Retrieve it with:

  ```bash
  kubectl get secret <release>-valtimo-demo-backend \
    -o jsonpath='{.data.keycloak-admin-password}' | base64 -d
  ```

- Configure the chart by setting the public URLs for frontend and Keycloak:

  ```yaml
  publicUrls:
    frontend: https://valtimo.demo.example
    keycloak: https://auth.demo.example/auth

  keycloak:
    webAuthn:
      rpId: valtimo.demo.example
      passwordlessRpId: auth.demo.example
  ```

  The RP IDs must match the effective domain served over TLS so browsers accept
  passkey registration.

## License

EUPL-1.2
