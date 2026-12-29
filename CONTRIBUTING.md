# Contributing to Valtimo Epistola Plugin

Thank you for your interest in contributing to the Valtimo Epistola Plugin! This document provides guidelines and information for contributors.

## Code of Conduct

By participating in this project, you agree to abide by our [Code of Conduct](CODE_OF_CONDUCT.md).

## Getting Started

For development setup instructions, see the [README](README.md). In short:

1. Install mise so the repo can provision Java 21, Node.js 24.18.0, Gradle 9.2.0, and pnpm 11.15.1 from `.mise.toml`
2. Start local infrastructure: `docker compose -f docker/docker-compose.yml --profile server up -d`
3. Build the frontend plugin: `pnpm build:plugin`
4. Start the test-app backend: `./gradlew :test-app:backend:bootRun --args='--spring.profiles.active=dev'`
5. Start the test-app frontend: `pnpm start`

## How to Contribute

### Reporting Bugs

Found a bug? Please [open an issue](../../issues/new?template=bug_report.yml) with:

- Clear description of the problem
- Steps to reproduce
- Expected vs actual behavior
- Environment details (OS, Java/Node version)

### Suggesting Features

Have an idea? [Open a feature request](../../issues/new?template=feature_request.yml) describing:

- The problem you're trying to solve
- Your proposed solution
- Any alternatives you've considered

### Improving Documentation

Documentation improvements are always welcome! [Open a documentation issue](../../issues/new?template=documentation.yml) or submit a PR directly.

### Submitting Code

1. Fork the repository
2. Create a feature branch (see naming conventions below)
3. Make your changes
4. Ensure tests pass
5. Submit a pull request

## Development Workflow

### Branch Naming

Use descriptive branch names with these prefixes:

| Prefix      | Purpose               |
| ----------- | --------------------- |
| `feat/`     | New features          |
| `fix/`      | Bug fixes             |
| `docs/`     | Documentation changes |
| `chore/`    | Maintenance tasks     |
| `refactor/` | Code refactoring      |

**Examples:**

- `feat/add-batch-generation`
- `fix/polling-timeout-bug`
- `docs/update-configuration-guide`

### Commit Conventions

We use [Conventional Commits](https://www.conventionalcommits.org/). This enables automatic semantic versioning.

**Format:** `<type>: <description>`

| Type       | Description                             |
| ---------- | --------------------------------------- |
| `feat`     | New feature                             |
| `fix`      | Bug fix                                 |
| `docs`     | Documentation only                      |
| `chore`    | Maintenance, dependencies               |
| `refactor` | Code change that neither fixes nor adds |
| `test`     | Adding or updating tests                |

**Examples:**

```
feat: add PDF export functionality
fix: resolve polling timeout on large documents
docs: update plugin configuration guide
```

**Breaking Changes:**

- Add `!` after type: `feat!: remove deprecated API`
- Or add `BREAKING CHANGE:` in the commit footer

### Commit Signing

Commits should be signed. To configure SSH commit signing:

1. Go to GitHub > Settings > SSH and GPG keys
2. Click "New SSH key"
3. Select **"Signing Key"** as the key type
4. Paste your public key

Then configure Git:

```bash
git config commit.gpgsign true
git config gpg.format ssh
git config user.signingkey ~/.ssh/id_ed25519.pub
```

### Code Style

#### Java (Backend)

- Standard Java conventions with Lombok where appropriate
- EditorConfig is configured for consistent formatting
- Use `@PluginProperty` keys that exactly match frontend field names

#### Angular (Frontend)

- Follow existing component patterns in `frontend/plugin/src/lib/`
- Add both `nl` and `en` translations in `epistola.specification.ts`
- Use standalone components (Angular 19)

### Testing Requirements

- All PRs must pass CI checks
- New features should include tests
- **Backend:** JUnit 5 with Testcontainers (requires Docker)
- **Frontend:** Add tests for new components/utilities

Run tests locally:

```bash
# Backend
./gradlew :backend:plugin:test

# Frontend
cd frontend/plugin && pnpm test

# Test-app browser integration suite (headless, single run)
CI=true pnpm --filter gzac-frontend-template test
```

The Karma test application uses `CHROME_BIN` when it is provided. Otherwise it
checks common Brave stable, beta, and nightly installation paths on macOS, Linux,
and Windows. Set `BRAVE_BIN` when Brave is installed elsewhere.

### Signatures of epistola-contract

The build accepts an `app.epistola.contract` artifact only when it carries a valid signature from
Epistola's signing key, `9ADB 8729 8F6C A9AD E75F C335 2B9D 7373 4210 2D96`. This holds for every
repository it can come from, Maven Central and `packages.epistola.app` alike, so a registry that was
broken into cannot feed the build another contract. The rule is the Suite's, word for word.

- The rule is in `gradle/verification-metadata.xml`, the public key in
  `gradle/verification-keyring.keys`. Gradle asks no key server.
- A version bump needs no change here. **"Dependency verification failed" on a contract artifact
  means it is not what Epistola signed**: find out why, and do not add a checksum or another key to
  get past it.
- A contract you built yourself is not signed. Publish it to `~/.m2` as `<version>-local.<suffix>`,
  the only versions accepted without a signature, and never merge such a version.
- Nothing else is checked: Valtimo's dependencies and the plugin's other libraries are trusted as
  before.

When the key is extended (it expires 2027-12-27), replace `gradle/verification-keyring.keys` with
the new public key; its fingerprint stays the same.

## Pull Request Process

1. **Create your PR** with a clear description
2. **Link related issues** using keywords (e.g., "Closes #123")
3. **Ensure CI passes** - all checks must be green
4. **Wait for review** - maintainers will review your PR
5. **Address feedback** - make requested changes
6. **Get merged!** - once approved, your PR will be merged

### What to Expect

- Initial response within a few days
- Constructive feedback focused on code quality
- Possible requests for changes or clarification
- Appreciation for your contribution!

## Issue Labels

Labels are automatically managed via [`.github/labels.yml`](.github/labels.yml). Key labels include:

| Label                         | Description                |
| ----------------------------- | -------------------------- |
| `bug`                         | Something isn't working    |
| `feature`                     | New feature request        |
| `documentation`               | Documentation improvements |
| `good first issue`            | Good for newcomers         |
| `help wanted`                 | Extra attention needed     |
| `backend`                     | Java/Spring Boot related   |
| `frontend`                    | Angular plugin related     |
| `priority: critical/high/low` | Issue priority             |
| `status: blocked/in progress` | Current status             |

See the [labels config](.github/labels.yml) for the complete list.

## Questions?

For questions and discussions, please use [GitHub Discussions](../../discussions) rather than opening an issue.

## License

By contributing, you agree that your contributions will be licensed under the same license as the project (EUPL-1.2).

---

Thank you for contributing to the Valtimo Epistola Plugin!
