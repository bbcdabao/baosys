# BaoSys system architecture

[简体中文](system_architecture.md) | **English**

This document describes the repository's current modules, call flow, and boundaries. Implementation references include the [root POM](../../pom.xml), [Manager configuration](../../baosys-manager/baosys-manager-service/src/main/resources/application.yml), and [gateway configuration](../../baosys-manager-web/src/main/resources/application.yml).

## 1. System context

```mermaid
flowchart LR
    User["Administration user"] --> UI["baosys-manager-ui<br/>Vue SPA"]
    UI -->|"/api/baosys-manager/**"| Gateway["baosys-manager-web<br/>Gateway + SPA Host"]
    Gateway -->|"/baosys-manager/**"| Manager["baosys-manager-service<br/>Accounts, authorization server, sessions"]
    Manager --> DB[("PostgreSQL / manager schema")]
```

The runnable application consists of UI, Manager Web, Manager Service, and PostgreSQL. The default gateway configures only Manager routes and no other business-subsystem routes. The default system catalog contains only `MGR`; other projects can register their own systems.

## 2. Layer responsibilities

| Layer | Module | Current responsibilities |
|---|---|---|
| Frontend | manager-ui | Vue pages, routing, localization, in-memory user state, permission display, Axios requests, CSRF acquisition, and refresh with a single retry after 401 |
| Access | manager-web | API routing, shared Cookie/Bearer JWT authentication, configured system access authorization, CSRF, Bearer forwarding, static resources, and SPA fallback |
| Business | manager-service | Shared login, OAuth2/OIDC authorization server, account CRUD, permission catalog, login records, revocation, and auditing |
| Shared contracts | common-api | `ApiResponse<T>` and `PageResponse<T>` |
| Shared security | common-security-core | Security configuration properties, JWT validation contract, permission conversion, shared cookie constants |
| MVC infrastructure | common-resource | JWT decoder, resource security, Servlet errors, tracing and MVC async configuration |
| Gateway infrastructure | common-gateway | Reactive JWT, security chain, CSRF, token relay, errors, tracing, SPA and optional OAuth2 client integration |

Manager Service uses `app + infra` layers. Controllers call application services, which orchestrate mappers and infrastructure. `app/services/BrowserAuthAppService` orchestrates shared login; `app/services/impl/BrowserLoginTransaction` handles login completion, refresh, and logout transactions; `infra/security/AccountAuthenticator` checks passwords outside transactions. There is no separate Domain/Agent layer.

The shared `TokenIssuer` lives in `common-security-core` and is wired by Manager Service for JWT issuance; there is no separate issuer module. `baosys-common` provides error codes, trace IDs and managed executors; Web error handling and tracing live in common-resource and common-gateway. The gateway does not access business databases, and frontend permission display is not a trusted authorization boundary.

## 3. Build dependencies

Arrows below represent direct project module dependencies, not root POM aggregation:

```mermaid
flowchart TD
    Resource["common-resource"] --> Core["common-security-core"]
    Gateway["common-gateway"] --> Core
    Resource --> Common["common"]
    Gateway --> Common
    Common --> CommonApi["common-api"]
    Api["manager-api"] --> CommonApi["common-api"]
    Service["manager-service"] --> Api
    Service --> CommonApi
    Service --> Core
    Service --> Resource
    Web["manager-web"] --> Gateway
    Web -. "Build and copy dist" .-> UI["manager-ui"]
```

The root reactor aggregates five shared modules, the Manager aggregator, and Manager Web. Manager includes API and Service. The Web build plugins integrate the UIs. See [Maven dependency boundaries](dependency-boundaries.en.md) for scopes and verification.

## 4. HTTP path model and reserved paths

### 4.1 Business request and SPA layering

| Layer | General pattern | Manager example |
|---|---|---|
| Frontend SPA entry | `/baosys-<slug>/` | `/baosys-manager/` (308 redirect adds trailing slash while preserving query params) |
| Browser API entry | `/api/baosys-<slug>/v1/...` | `/api/baosys-manager/v1/users` |
| Gateway route match | `/api/baosys-<slug>/**` | `/api/baosys-manager/**` |
| After `StripPrefix=1` | `/baosys-<slug>/v1/...` | `/baosys-manager/v1/users` |
| Service context path | `/baosys-<slug>` | `/baosys-manager` |
| Controller API prefix | `/v1/...` | `/v1/users` |

### 4.2 Platform path conventions and reserved prefixes

| Category | Path pattern | Host / routing flow | Auth, authorization & CSRF boundary | Public exposure |
|---|---|---|---|---|
| **Business APIs** | `/api/baosys-<slug>/**` | Nginx preserves path → subsystem Gateway (`StripPrefix=1`) → Service | First-match entry authority via `access-rules` (e.g., `MGR`, `DEMO`); when gateway CSRF is enabled, cookie-based writes require CSRF (explicit `Authorization: Bearer` is exempt); unconfigured `/api/**` paths are denied (`denyAll`) | Yes (via Nginx → Gateway) |
| **Gateway CSRF** | `/api/baosys-<slug>/csrf` | Handled locally by each subsystem Gateway (`CsrfController`) | Automatically permitted; must match `/api/[a-zA-Z0-9-]+/csrf`, and each gateway must set a platform-unique `csrf-cookie-name` | Yes (via Nginx → Gateway) |
| **Shared browser auth APIs** | `/api/baosys-manager/v1/browser-auth/**` | Manager Gateway → Manager Service | Permitted via gateway `permit-all-paths`; `BAOSYS_REFRESH_TOKEN` cookie path is scoped to `/api/baosys-manager/v1/browser-auth`; when gateway CSRF is enabled, writes remain CSRF-protected (not exempted by explicit Bearer headers) | Yes (via Nginx → Gateway) |
| **Global shared APIs** | `/api/baosys-manager/v1/users/me`<br/>`/api/baosys-manager/v1/systems` | Manager Gateway → Manager Service | Placed before the `MGR` rule without `permission`; require authentication only, not `MGR` entry access | Yes (via Nginx → Gateway) |
| **Frontend SPA & central auth views** | `/baosys-<slug>/` (Hash routing)<br/>`/baosys-manager/#/login`<br/>`/baosys-manager/#/sign-out` | Nginx strips prefix → subsystem Gateway static hosting | Static assets are public; all subsystems redirect sign-in and sign-out to Manager `#/login` and `#/sign-out` | Yes (via Nginx → Gateway) |
| **OAuth 2.1 / OIDC endpoints** | `/baosys-manager/oauth2/**` (`authorize`/`token`/`jwks`/`revoke`/`introspect`)<br/>`/baosys-manager/userinfo`<br/>`/baosys-manager/connect/logout` | Nginx preserves path directly to Manager Service (bypasses Gateway) | Managed by Spring Authorization Server; PKCE `S256` is mandatory for authorization code requests; internal verifiers can fetch JWKS over the private network | Optional (expose via Nginx only when serving external OAuth clients) |
| **OAuth / OIDC discovery** | `/baosys-manager/.well-known/openid-configuration`<br/>`/.well-known/oauth-authorization-server/baosys-manager` | Nginx directly to Manager Service (the latter rewrites to `/baosys-manager/.well-known/oauth-authorization-server`) | Public read-only metadata following OIDC Discovery and RFC 8414 conventions | Optional (same as above) |
| **Gateway OAuth2 client (optional)** | `/oauth2/authorization/*`<br/>`/login/oauth2/code/*`<br/>`/logout` | Subsystem Gateway (only when `baosys.security.gateway.browser-oauth2-enabled=true`) | Mutually exclusive with the default shared-cookie mode; disabled by default on Manager Web | Only for gateways enabling this mode |
| **Service framework paths** | `/login`, `/logout`, `/error` | Manager Service (under context path) | Intercepted by `AuthorizationServerConfiguration`'s `loginChain`; redirects to the shared Vue login page instead of rendering Spring's default login form | No |
| **Health probes & Actuator** | `/actuator/health/**`, `/actuator/info`<br/>`/actuator/metrics`, `/actuator/gateway` (gateway read-only) | Local on each Gateway and Service | Shared baselines permit only `/actuator/health/**` and `/actuator/info` (`health.show-details=never`); all other `/actuator/**` endpoints require authentication | **No (internal / probes only)** |
| **API docs** | `/swagger-ui/**`, `/v3/api-docs/**` | Manager Service (under context path) | Permitted in Manager Service's override section for local/internal debugging | **No (internal / dev only)** |

### 4.3 Fallback exclusions and configuration rules

- **SPA fallback exclusions**: `SpaWebAutoConfiguration` always excludes `api`, `actuator`, `assets`, `oauth2`, `login/oauth2`, `logout`, and `csrf` from falling back to `index.html`; the shared gateway baseline (`baosys/gateway.yml`) also sets `baosys.spa.fallback.excluded-prefixes: [baosys-]` so one gateway does not swallow another subsystem's paths.
- **Full-list override semantics**: Spring Boot replaces list properties rather than appending. Any application overriding `permit-all-paths` must explicitly keep `/actuator/health/**` and `/actuator/info`.
- See [nginx-path-routing.conf](../nginx-path-routing.conf) and [Setup and deployment](../development.en.md#path-based-deployment-and-subsystem-integration) for reverse-proxy routing templates, and [Subsystem Integration Guide](../subsystem-integration-guide.md) for naming constraints when adding new subsystems.

## 5. Authentication and authorization flow

Internal browsers submit credentials through the Manager login page. `/v1/browser-auth/login` issues HttpOnly Access/Refresh cookies shared on the same host. Cookies do not distinguish ports. Allowed return origins are validated against the system catalog's `ui-base-url` and `home-path`.

The gateway establishes JWT identity from an explicit Authorization header or the Access Cookie. An explicit header takes precedence, with no cookie fallback even if invalid. Authorization then uses the first matching rule in `baosys.security.gateway.access-rules`:

1. `/api/baosys-manager/v1/users/me` and `/api/baosys-manager/v1/systems` require authentication only.
2. `/api/baosys-manager/**` requires the `MGR` authority.
3. Other unconfigured `/api/**` paths are denied.
4. Shared login endpoints in `permit-all-paths` are treated as public first; when gateway CSRF is enabled (`CSRF_ENABLED=true`, disabled by default), writes remain subject to gateway CSRF validation (not exempted by explicit Bearer headers), while Manager Service runs behind the gateway without repeating request Origin checks.

The gateway removes spoofable user/tenant identity headers and forwards a Bearer token from the authenticated JWT. Service verifies the signature again and checks specific API permissions with `@PreAuthorize`. Resource services do not apply a universal system access permission check.

Business Access JWTs use `permissions` as their sole authorization source and do not issue `scope`, `system_type`, or `systemType`. JWT `sub` is the login record ID; current-user lookup resolves it to an account ID.

Manager UI attempts one shared refresh for 401 responses from non-authentication APIs and coalesces concurrent refresh requests. Refresh failure or another 401 after retry leads to login; 403 does not trigger refresh. Spring Authorization Server provides external OAuth2/OIDC authorization code flows, sharing authorization persistence and account revocation with internal cookie login. See [Authentication and sessions](../modules/manager/auth_and_session.en.md).

## 6. Data ownership

Manager owns the PostgreSQL `manager` schema by default. The sole migration, `V1__init_manager.sql`, creates seven business/framework tables:

- `user_info`, `user_login`, and `permission_change_audit`.
- `oauth2_authorization` and `oauth2_authorization_consent`.
- `spring_session` and `spring_session_attributes`.

Flyway separately maintains `flyway_schema_history_manager`. V1 also creates the cleanup function and authorization revocation triggers. There is no V2/V3/V4 upgrade chain; V1 is not an upgrade script for an old database. See [Database design](../modules/manager/database_design.en.md) for schemas and lifecycles.

Other business services should cooperate through public APIs rather than reading Manager tables directly. Entities do not cross service boundaries. Common API holds shared responses, and each business API JAR owns its DTOs.

## 7. Configuration and deployment

| Unit | Default port | Artifact / notes |
|---|---:|---|
| Manager Service | 9090 | `baosys-manager.jar` |
| Manager Web | 8080 | `baosys-manager-web.jar`, including Vue production resources |
| PostgreSQL | 5432 | Default database `app_db`, schema `manager` |
| Vite development server | 5173 | Frontend development only |

`JWT_JWK_SET_LOCATION` points to an external persistent signing JWK file; `OAUTH2_CLIENT_SECRET_HASH` supplies the OAuth2 client secret. `JWT_ISSUER` defaults to `http://localhost:9090/baosys-manager` across Manager Service (authorization server and resource server) and Manager Web; keep overrides aligned across both services to avoid issuer validation failures.

The system and permission catalog comes from the root [baosys-systems.yml](../../baosys-systems.yml), copied into Manager Service at build time. `BAOSYS_SYSTEMS_CONFIG` can select an external catalog at runtime. The default catalog contains only MGR. Configuration changes require a restart; there is no online catalog editing API.

## 8. Cross-cutting capabilities and current boundaries

| Capability | Implementation |
|---|---|
| Response wrappers and pagination | common-api |
| Business exceptions and Trace ID | Manager `GlobalExceptionHandler` and `ServletTraceFilter` |
| Log formatting | Executable modules' `logback-spring.xml` |
| Health checks | Spring Boot Actuator |
| Database migrations | Manager Flyway |
| Account authorization auditing | `permission_change_audit`, in the account write transaction |
| Account revocation | Application services and database triggers |
| Frontend build | Manager Web Maven plugin |

Roles, organizations, tenants, data permissions, Redis, message queues, and a distributed tracing platform are not implemented. Nacos dependencies and configuration are commented examples only; default routing uses fixed service URLs.

A new service requires API/Service modules, independent data ownership, gateway routes, `access-rules`, and system permission catalog updates. A catalog entry alone creates neither a service nor a route. See the [Manager permission model](../modules/manager/permission_model.en.md).
