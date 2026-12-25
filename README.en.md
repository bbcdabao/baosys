<div align="center">
  <img src="docs/assets/banner-en.svg" alt="BaoSys Multi-Subsystem Platform Foundation" width="100%" />

  <br /><br />

  [![Java](https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](pom.xml)
  [![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-6DB33F?style=flat-square&logo=springboot&logoColor=white)](pom.xml)
  [![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2026.0.0-6DB33F?style=flat-square&logo=spring&logoColor=white)](pom.xml)
  [![Vue](https://img.shields.io/badge/Vue-3.5%20%2B%20Arco%20Design-4FC08D?style=flat-square&logo=vuedotjs&logoColor=white)](baosys-manager-ui/package.json)
  [![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17%20%2B%20Flyway-4169E1?style=flat-square&logo=postgresql&logoColor=white)](docs/modules/manager/database_design.en.md)
  [![OAuth 2.1](https://img.shields.io/badge/OAuth%202.1-PKCE%20S256-165DFF?style=flat-square)](docs/modules/manager/auth_and_session.en.md)
  [![CI/CD](https://img.shields.io/badge/Single--Server%20CI%2FCD-Jenkins%20%2B%20Docker-D24939?style=flat-square&logo=jenkins&logoColor=white)](cicd/README.md)

  <p>
    <strong>A multi-subsystem platform foundation for solo developers and small teams</strong><br />
    Centralized Auth, Two-Tier Permissions &amp; Session Audit · Independent Subsystems · Single-Server Jenkins CI/CD
  </p>

  <p>
    <a href="README.md">简体中文</a> ·
    <strong>English</strong> ·
    <a href="#-ui-preview">UI Preview</a> ·
    <a href="#-architecture--two-tier-permissions">Architecture</a> ·
    <a href="#-single-server-cicd--runtime">Single-Server CI/CD</a> ·
    <a href="#-5-minute-quick-start">Quick Start</a> ·
    <a href="#-documentation">Documentation</a>
  </p>
</div>

---

## ✨ Why BaoSys?

As you build admin consoles, workflow apps, and internal tools, rebuilding authentication, permissions, session management, and deployment pipelines in every repository wastes time.

**BaoSys** centralizes accounts, sign-in, permission catalogs, and session auditing inside **Manager**, while keeping every business subsystem **independent in code, API prefix, UI path, and database schema**.

| Highlight | What It Gives You |
| :--- | :--- |
| **🧩 Multi-Subsystem Foundation** | Centralized system catalog ([baosys-systems.yml](baosys-systems.yml)) for subsystem codes, base URLs, and permissions; shared sign-in redirects back to target pages or lists authorized systems |
| **🔐 Production-Grade Two-Tier Security** | Gateways enforce subsystem entry permissions (`MGR`/`DEMO`) & CSRF; resource services enforce `@PreAuthorize` API permissions and stable account ownership via `JwtAccountId`; built-in OAuth 2.1 (PKCE `S256`) & RS256 JWKS |
| **🧱 Strictly Isolated Modules** | Reactive gateway (`baosys-common-gateway`) and Servlet MVC resource (`baosys-common-resource`) adapters are mutually exclusive, verified by automated isolation checks and a runnable second-subsystem example ([examples/notes/](examples/notes/README.md)) |
| **🚀 One-Server CI/CD + Runtime** | Self-contained [cicd/](cicd/README.md) kit supporting **Webhook push** and **SCM polling** triggers, directory-based Docker namespace isolation for multi-instance hosts, pre-install directory/port guards, optional bundled PostgreSQL 17, versioned local Docker images, and fast rollback |
| **🎨 Modern Shared Frontend Baseline** | Vue 3 + TypeScript + Arco Design + shared `@baosys/common-ui` package (cross-tab refresh coordination, i18n, light/dark themes, and [frontend conventions](docs/frontend-conventions.md)) |

> [!NOTE]
> **Intentional Scope**: BaoSys stays focused and readable. Permissions are currently assigned directly to accounts (RBAC roles, organizations, and multi-tenancy are intentionally left for your own domain model), and the system configuration view is a UI scaffold.

---

## 🖼️ UI Preview

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-workflow-editor-light.png" alt="Visual AI Workflow Editor" /><br />
      <sub><b>Visual AI Workflow Canvas</b> · 8 node types, Dagre auto-layout, upstream variable chips &amp; governed HTTP APIs</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-workflow-condition-light.png" alt="Visual IF/ELSE Condition Builder" /><br />
      <sub><b>Visual IF / ELSE Condition Builder</b> · Zero hand-typed expressions, default fallback &amp; interactive Dry-Run</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-templates-light.png" alt="API Connectors & One-Click Workflow Generation" /><br />
      <sub><b>API Connectors &amp; One-Click Workflow</b> · Multi-step REST flows, risk levels &amp; instant visual workflow generation</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/ai-chat-light.png" alt="AI Chat & Voice Workbench" /><br />
      <sub><b>AI Chat &amp; Voice Workbench</b> · Live SSE streaming, intent clarification, RAG citations &amp; bidirectional voice</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/users-light.png" alt="User Permissions & Global AI Floating Assistant" /><br />
      <sub><b>User &amp; Multi-Subsystem Grants + Floating AI Assistant</b> · Cross-subsystem authorization with zero-intrusion AI launcher</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/assets/screenshots/systems-light.png" alt="Authorized Subsystems Tree" /><br />
      <sub><b>Authorized Subsystems Tree</b> · Clear separation of MGR &amp; AI entry and fine-grained API permissions</sub>
    </td>
  </tr>
</table>

---

## 🏗️ Architecture & Two-Tier Permissions

BaoSys uses **same-origin path-based routing** with clean separation between gateway entry authorization and resource-server API authorization. Business subsystems never query Manager's database.

```mermaid
flowchart LR
    Browser["🌐 Browser / OAuth 2.1 Clients"]
    Nginx["🔀 Nginx Entry Point<br/>Path Routing · Trusted Forwarding Headers"]

    subgraph MGR["Manager Core (Auth Server + Admin)"]
        MWeb["baosys-manager-web<br/>WebFlux Gateway · SPA<br/>Entry check: MGR / CSRF"]
        MSvc["baosys-manager-service<br/>OAuth 2.1 / OIDC · JWKS<br/>@PreAuthorize: MGR:*:*"]
        MDB[("PostgreSQL<br/>schema: manager")]
        MWeb -->|Bearer JWT| MSvc
        MSvc --> MDB
    end

    subgraph SUB["Independent Subsystems (e.g. examples/notes)"]
        SWeb["baosys-notes-web<br/>WebFlux Gateway · SPA<br/>Entry check: DEMO / CSRF"]
        SSvc["baosys-notes-service<br/>@PreAuthorize: DEMO:*:*<br/>Ownership via JwtAccountId"]
        SDB[("PostgreSQL<br/>schema: notes")]
        SWeb -->|Bearer JWT| SSvc
        SSvc --> SDB
    end

    Browser --> Nginx
    Nginx -->|"/baosys-manager/*<br/>/api/baosys-manager/*"| MWeb
    Nginx -->|"/baosys-manager/oauth2/*<br/>/.well-known/*"| MSvc
    Nginx -->|"/baosys-notes/*<br/>/api/baosys-notes/*"| SWeb
    SWeb -.->|"Public JWKS"| MSvc
    SSvc -.->|"Public JWKS"| MSvc
```

- **Entry authorization at the gateway**: Gateways verify subsystem entry authorities (e.g., `MGR`, `DEMO`) and relay HttpOnly cookie sessions as Bearer JWTs downstream.
- **API & ownership authorization at the service**: Resource services enforce fine-grained `@PreAuthorize` rules (`DEMO:note:create`) and isolate business records via `JwtAccountId.require(jwt)`.
- **Offline JWT verification**: Subsystems verify tokens via Manager's public JWKS endpoint with zero database coupling.

---

## 🚀 Single-Server CI/CD & Runtime

For small teams without dedicated DevOps infrastructure, the self-contained **[cicd/](cicd/README.md)** kit turns **one Linux server** into both an automated Jenkins CI/CD host and the live BaoSys runtime (with optional bundled PostgreSQL 17 and Nginx path routing):

```mermaid
flowchart LR
    Dev["👩‍💻 Push to Git<br/>Gitea / Gitee / GitHub / GitLab"]
    Push["⚡ Webhook Push<br/>Instant trigger"]
    Poll["⏱️ SCM Polling<br/>No public IP required"]
    Jenkins["🏗️ Jenkins Container<br/>JDK 25 + Maven + Vue 3<br/>Commit deduplication"]
    Docker["🐳 Versioned Local Images<br/>Keep N releases for rollback"]
    Runtime["🖥️ Local Runtime<br/>baosys-manager + web<br/>Nginx Health Probe + PG 17"]

    Dev -->|Public / LAN Gitea| Push --> Jenkins
    Dev -->|Private LAN server| Poll --> Jenkins
    Jenkins --> Docker --> Runtime
```

```bash
# Upload cicd/ to your Linux server, copy and edit cicd/cicd.env, then run the installer (Docker, secrets, signing keys, PostgreSQL 17, and Jenkins)
cp cicd/cicd.env.example cicd/cicd.env && vi cicd/cicd.env
sudo bash cicd/install-cicd.sh

# Run multiple isolated instances on the same host (uses the --install-dir basename as Docker namespace, network, and image prefix)
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-dev --repo https://github.com/your-org/baosys.git --branch dev

# To switch repository/branch or update cicd templates later, prepare cicd/cicd.env in the target branch's cicd/ directory and re-run install-cicd.sh
sudo bash cicd/install-cicd.sh --install-dir /opt/baosys-cicd --repo https://github.com/your-org/baosys.git --branch dev
```

👉 See **[cicd/README.md](cicd/README.md)** for Webhook setup, polling mode, external PostgreSQL, rollback, and onboarding new subsystems.

---

## ⚡ 5-Minute Quick Start

### Option A: Single-Server Linux Installer (Recommended for Small Teams)

Use **[cicd/](cicd/README.md)** on a clean Ubuntu / Debian / Rocky / CentOS server to spin up both CI/CD and the live application, then open `http://<SERVER_HOST>:8080/baosys-manager/`.

### Option B: Local Development & Packaging

Prerequisites: JDK 25, Maven 3.9+, Node.js `>=22.4.0`, and PostgreSQL 17 (or Docker).

```powershell
# 1. Start local PostgreSQL 17 (skip if you already have a database named app_db)
docker run --name baosys-postgres -e POSTGRES_DB=app_db -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres123456 -p 5432:5432 -d postgres:17-alpine

# 2. Build backend & frontend artifacts (collected into out/)
mvn verify -DskipTests

# 3. Launch Manager Service + Manager Web (auto-generates signing key & default admin: admin / LocalAdmin123!)
.\startup.bat       # Windows
# bash startup.sh   # Linux / macOS
```

Open `http://localhost:8080/baosys-manager/` to explore the management UI.

<details>
<summary><b>Expand: Frontend HMR Dev Mode & Optional Second Subsystem Example (examples/notes)</b></summary>

- **Live UI development**: Run `baosys-manager-service` (`9090`), `baosys-manager-web` (`8080`), and `npm --prefix baosys-manager-ui run dev`, then visit `http://localhost:5173/baosys-manager/` (see [docs/development.en.md](docs/development.en.md)).
- **Build the optional second subsystem (`DEMO`)**:
  ```powershell
  mvn -Pexamples verify -DskipTests
  ```
  See [examples/notes/README.md](examples/notes/README.md).

</details>

---

## 📦 Project Structure & Module Boundaries

Shared adapters strictly isolate WebFlux (gateway) from Servlet MVC (resource server), continuously verified by `node scripts/check-dependency-isolation.cjs --examples`.

```mermaid
flowchart TB
    API["baosys-common-api<br/>Zero deps · ApiResponse / PageResponse"]
    COMMON["baosys-common<br/>Errors · TraceId · Executors · Password · Ops defaults"]
    SECCORE["baosys-common-security-core<br/>JWT verification & issuance · Permissions · Cookies"]
    GW["baosys-common-gateway<br/>WebFlux security · CSRF · SPA · Reactive errors"]
    RES["baosys-common-resource<br/>MVC security · JwtAccountId · Servlet errors & async"]

    API --> COMMON
    COMMON --> GW
    SECCORE --> GW
    COMMON --> RES
    SECCORE --> RES

    GW --> MWEB["baosys-manager-web / baosys-notes-web"]
    RES --> MSVC["baosys-manager-service / baosys-notes-service"]
```

<details>
<summary><b>Expand full module table</b></summary>

| Module | Responsibility |
| :--- | :--- |
| `baosys-common-api` | Shared response (`ApiResponse`) and pagination (`PageResponse`) contracts; zero dependencies |
| `baosys-common` | Base utilities, trace IDs, bounded executors, unified `PasswordEncoder`, logging & ops defaults |
| `baosys-common-security-core` | Shared JWT verification/issuance, permission converter, shared cookies, and endpoint-access config base |
| `baosys-common-resource` | MVC resource security (`ResourceSecurityProperties`, `JwtAccountId`), Servlet error handling, tracing & async |
| `baosys-common-gateway` | WebFlux gateway security (`GatewaySecurityProperties`, CSRF), reactive errors, tracing & SPA hosting |
| `baosys-common-ui` | Shared frontend TypeScript package `@baosys/common-ui` (auth coordination, requests, layout, i18n, theme) |
| `baosys-manager/baosys-manager-api` | Manager API contracts and DTOs |
| `baosys-manager/baosys-manager-service` | Business logic, OAuth 2.1 authorization server, session audit & database access (port `9090`) |
| `baosys-manager-web` | API gateway and static SPA host (port `8080`) |
| `baosys-manager-ui` | Vue 3 admin frontend (dev server on `5173`) |
| `examples/notes` | Optional (`-Pexamples`) minimal second-subsystem example (API/Service/Web/UI), system code `DEMO` |
| `cicd` | Self-contained single-server Jenkins CI/CD + runtime kit (Webhook & polling triggers, optional PostgreSQL, Nginx routing) |

</details>

---

## 📚 Documentation

| Category | Document | Description |
| :--- | :--- | :--- |
| **🤖 AI Hub & Plan** | **[Enterprise AI Assistant Dual-Core Architecture](docs/aiplan/enterprise-ai-architecture.en.md)** | "Business Execution Layer × Enterprise Model Brain Layer" blueprint, LUI + GUI widgets & phased rollout |
| | [BaoSys AI Hub (`baosys-ai`) Guide](docs/modules/ai/README.md) | Voice interaction, pluggable LLMs, multi-step RESTful workflows, inline widgets & 3-minute quickstart (Chinese) |
| **🚀 Setup & Ops** | **[Single-Server CI/CD Kit](cicd/README.md)** | One-server Jenkins + runtime installer, Webhook/polling triggers & fast rollback (Chinese) |
| | [Setup and deployment](docs/development.en.md) | Local startup, signing keys, public Nginx TLS & reproducible E2E smoke tests |
| | [Environment variables](docs/environment-variables.en.md) | Reference for backend, catalog, frontend build, and test variables |
| **🧩 Integration** | **[Subsystem Integration Guide](docs/subsystem-integration-guide.md)** | Complete checklist and acceptance criteria for adding a new subsystem (Chinese) |
| | [Minimal Second Subsystem](examples/notes/README.md) | Runnable `DEMO` Notes subsystem reference (`-Pexamples`) |
| | [System Catalog](baosys-systems.yml) | Subsystem codes, UI base URLs, and permission catalog definition |
| **🏛️ Architecture** | [System architecture & path conventions](docs/architecture/system_architecture.en.md) | Layer boundaries, HTTP path model, and reserved path reference (API / OAuth 2.1 / Actuator) |
| | [System design](docs/system.en.md) | Request flow, authentication, authorization, APIs, and database |
| | [Shared infrastructure](docs/shared-infrastructure.en.md) | SPA hosting, stable `account_id`, frontend auth coordination, logging & ops |
| | [Maven dependency boundaries](docs/architecture/dependency-boundaries.en.md) | Layering rules, dependency hygiene, and isolation verification |
| | [Development conventions](docs/conventions.en.md) & [Frontend conventions](docs/frontend-conventions.md) | Backend layering, Flyway rules, and frontend store/UI contracts |
