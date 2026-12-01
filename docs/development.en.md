# Setup and deployment

[简体中文](development.md) | **English**

The system has not yet been deployed; initialize it against an empty database. Commands below run from the repository root unless stated otherwise. Environment variable examples use PowerShell; set them in each service's own terminal.

## Environment and build

Requires JDK 17, Maven 3.9+, Node.js 22.4+ (pinned to `v22.4.0` / npm `10.8.1` to match the locked `vue-i18n` and root POM), and PostgreSQL 17. Database integration tests and E2E proxy tests require Docker.

```powershell
docker run --name baosys-postgres -e POSTGRES_DB=app_db -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres123456 -p 5432:5432 -d postgres:17-alpine
mvn install -DskipTests "-Dskip.frontend=true"
npm --prefix baosys-manager-ui ci
```

If PostgreSQL is already available, create `app_db` and configure its connection settings instead of starting a container. On Windows, use `npm.cmd` if `npm.ps1` is blocked.

## Start packaged applications with one command

After `mvn verify` (or `mvn install`), run `bash startup.sh` on Linux (Bash 4.3+) or `.\startup.bat` on Windows. The scripts locate `out` relative to their own location and start only `baosys-manager.jar` and `baosys-manager-web.jar` by default, using absolute JAR paths with `.run/` as the working directory. Console logs remain in the current terminal. Ctrl+C or any application exit stops the other processes started by this invocation and returns an exit code.

Pass JAR filenames from `out` to replace the default group, for example `bash startup.sh baosys-manager.jar "custom app.jar"` or `.\startup.bat baosys-manager.jar "custom app.jar"`. Filenames support spaces but cannot contain directory paths. All selected files are checked before runtime files are created. Unselected stale artifacts and samples are not started.

When `JWT_JWK_SET_LOCATION` is unset, the scripts use `.run/signing-jwks.json`. An existing `out/signing-jwks.json` is copied and compared byte for byte, leaving the old file intact. Different contents at the two locations stop startup and require an explicit key selection; neither file is overwritten. Only when both files are absent does JDK 17+ `java` on PATH run `scripts/GenerateSigningKey.java` to generate a key. Later starts reuse it; an empty file fails instead of being regenerated.

An explicit `JWT_JWK_SET_LOCATION` is passed through unchanged and skips local key migration and generation. `DEFAULT_ADMIN_ENABLED`, `DEFAULT_ADMIN_USERNAME`, and `DEFAULT_ADMIN_PASSWORD` use local defaults `true`, `admin`, and `LocalAdmin123!` only when unset or empty. Database and logging settings retain their environment values. Relative file paths resolve from `.run/`; use absolute paths or complete file URIs for external configuration.

`out/` collects reproducible application JARs; `.run/` holds local keys and logs. Normal builds do not clear `out`. `mvn clean` removes module `target` directories and each application's matching JAR in `out`, preserving legacy keys, logs, and `.run`. Old logs stay in place; new logs default to `.run`. These scripts are local-development helpers; separate keys and manual startup are described below.

## Prepare signing keys for the first run

Manager must load a persistent private JWKSet: RSA keys must be at least 2048 bits, each key must have a unique `kid`, `use=sig`, and `alg=RS256`, and exactly one key must contain private material. The following Node.js command generates a local development key in your user directory. Run it once and reuse the same file after restarting.

```powershell
node --input-type=module -e "import {generateKeyPairSync,randomUUID} from 'node:crypto'; import {mkdirSync,writeFileSync} from 'node:fs'; import {homedir} from 'node:os'; import {join} from 'node:path'; const dir=join(homedir(),'.baosys'); mkdirSync(dir,{recursive:true}); const {privateKey}=generateKeyPairSync('rsa',{modulusLength:2048}); const jwk={...privateKey.export({format:'jwk'}),kid:randomUUID(),use:'sig',alg:'RS256'}; writeFileSync(join(dir,'signing-jwks.json'),JSON.stringify({keys:[jwk]}),{flag:'wx',mode:0o600});"
```

This file contains a private key; do not commit it. Production deployments should use a separate key file with restricted access.

## Start the three processes

In the Manager Service terminal:

```powershell
$env:JWT_JWK_SET_LOCATION = ([System.Uri](Join-Path $HOME '.baosys/signing-jwks.json')).AbsoluteUri
$env:MANAGER_PUBLIC_ORIGIN = "http://localhost:5173"
$env:MANAGER_UI_URL_SUFFIX = "5173/baosys-manager/"
$env:DEFAULT_ADMIN_ENABLED = "true"
$env:DEFAULT_ADMIN_USERNAME = "admin"
$env:DEFAULT_ADMIN_PASSWORD = "LocalAdmin123!"
mvn -f baosys-manager/baosys-manager-service/pom.xml spring-boot:run
```

The default client secret is `{noop}local-dev-client-secret`; local development does not require `OAUTH2_CLIENT_SECRET_HASH`. This default and the example password are for local development only. For production, set `OAUTH2_CLIENT_SECRET_HASH` to an encoded value with a `{bcrypt}` prefix and use a separate administrator password. The current login page still uses the `baosys-web` registration settings; the gateway does not need a client secret.

Administrator creation is disabled by default. When enabled, the password must be at least 12 characters. Initialization only creates an account if the username does not exist; it does not overwrite existing passwords or permissions. Disable initialization after the first creation. Flyway runs V1 automatically; do not execute individual SQL statements manually. The default administrator's default login subsystem is MGR.

Under the repository's undeployed-first-release convention, the default subsystem column is included in V1: `user_info.default_system_type` is required, cannot be blank, and has no database default. Account writes must explicitly select a catalog system. A development database that has run the old V1 needs a separate migration preserving its data, or initialization in a new isolated schema. Do not overwrite historical checksums or delete existing users. Deployed databases must use an incremental Flyway migration to add the column, explicitly backfill each existing account's default system, and then apply the non-null constraint.

In the Manager Web terminal:

```powershell
mvn -f baosys-manager-web/pom.xml spring-boot:run "-Dskip.frontend=true"
```

In the frontend terminal:

```powershell
npm --prefix baosys-manager-ui run dev
```

Open `http://localhost:5173/baosys-manager/`. Vite proxies `/api`, including CSRF, to port 8080. The Service health endpoint is `http://localhost:9090/baosys-manager/actuator/health`; the gateway health endpoint is `http://localhost:8080/actuator/health`.

## Configuration reference

See [Environment Variable Reference](environment-variables.en.md) for the centralized list. The table below retains the most common settings and deployment-entry summary.

See [Service application.yml](../baosys-manager/baosys-manager-service/src/main/resources/application.yml) and [Web application.yml](../baosys-manager-web/src/main/resources/application.yml) for actual configuration.

| Variable | Process | Default or requirement |
|---|---|---|
| `DB_URL` | Service | `jdbc:postgresql://localhost:5432/app_db` |
| `DB_USERNAME / DB_PASSWORD` | Service | `postgres / postgres123456`, local defaults |
| `MANAGER_DB_SCHEMA` | Service | `manager`; the database user needs permission to create schemas |
| `MANAGER_PORT / MANAGER_CONTEXT_PATH` | Service | `9090 / /baosys-manager` |
| `MANAGER_FORWARD_HEADERS_STRATEGY` | Service | Defaults to `none`; use `framework` behind a trusted Nginx HTTPS entry point |
| `JWT_JWK_SET_LOCATION` | Service | Required; resource URI for the private JWKSet file |
| `OAUTH2_CLIENT_SECRET_HASH` | Service | Defaults to `{noop}local-dev-client-secret`; override with a separate encoded secret for production |
| `DEFAULT_ADMIN_ENABLED` | Service | `false` |
| `DEFAULT_ADMIN_USERNAME / DEFAULT_ADMIN_PASSWORD` | Service | `admin / empty` |
| `MANAGER_PUBLIC_ORIGIN` | Service | `http://localhost:8080`; use port 5173 for Vite development, without a path or trailing slash |
| `BASE_URL` | Service (system catalog) | `http://localhost:`; concatenated directly with each suffix |
| `MANAGER_UI_URL_SUFFIX` | Service (system catalog) | `8080/baosys-manager/`; use `5173/baosys-manager/` for Vite development |
| `VITE_MANAGER_UI_BASE_URL` | Frontend build | Other subsystems must provide the complete Manager UI base URL; Manager derives it from the current origin and Vite base by default |
| `BAOSYS_SYSTEMS_CONFIG` | Service | `classpath:baosys-systems.yml`; can be a full external catalog file URI |
| `GATEWAY_PORT` | Web | `8080` |
| `GATEWAY_TRUSTED_PROXIES` | Web | Empty by default; exact Java regex matching Nginx's connection source IP |
| `MANAGER_SERVICE_URL` | Web | `http://localhost:9090` |
| `JWT_ISSUER` | Both | Both default to `http://localhost:9090/baosys-manager`; no local override needed; keep overrides consistent |
| `JWT_JWK_SET_URI` | Both | Both default to `http://localhost:9090/baosys-manager/oauth2/jwks` |

The catalog is packaged from the repository root at build time. Rebuild after changes, or override it with `BAOSYS_SYSTEMS_CONFIG=file:/config/baosys-systems.yml` and restart. Retain `MGR` and its API permissions; every entry needs `ui-base-url` and `home-path`. Each base URL concatenates `BASE_URL` with its `*_UI_URL_SUFFIX`. The MGR base URL's origin must match `MANAGER_PUBLIC_ORIGIN`; `home-path` is relative to the subsystem root. The catalog directly defines the return URL allowlist; `SHARED_LOGIN_ALLOWED_ORIGINS` is no longer used. The platform registers only MGR by default; other subsystems must be deployed and integrated with shared login separately.

## Testing and packaging

```powershell
# Default unit tests exclude *IntegrationTest and do not require Docker
# Modules using Mockito attach byte-buddy-agent portably via Maven properties
mvn test "-Dskip.frontend=true"
# Full core backend tests: unit + gateway + Testcontainers PostgreSQL integration tests
mvn -Pintegration-tests verify "-Dskip.frontend=true"
# Cross-platform runtime dependency boundary check (--examples also checks examples/notes)
node scripts/check-dependency-isolation.cjs --examples
# Frontend type checking and production build (run Prettier on changed files only)
npm --prefix baosys-manager-ui run build
# Mocked-API browser suite: login returns, default-system form, fallback page, and same-origin two-tab auth
# Defaults to Edge locally and Chromium in CI; override with PLAYWRIGHT_CHANNEL
npm --prefix baosys-manager-ui run test:browser
# Full package including frontend (core modules); add -Pexamples to include the minimal second subsystem
mvn clean verify
# Build/startup lifecycle regression: temporary applications and keys, no database
node --test scripts/tests/lifecycle.test.cjs
```

The repository GitHub Actions workflow lives in [ci.yml](../.github/workflows/ci.yml), pinned to Temurin JDK 17, Node `22.4.0`, and Playwright Chromium, organized by cost:

- Required on every PR: core and `examples/notes` unit + PostgreSQL integration tests, cross-platform dependency isolation check, `lifecycle.test.cjs`, `npm ci` + build for Manager UI and Notes UI, and the mocked-API browser regression suite (`mvn test` never substitutes for full verification).
- On pushes to `main`, release tags, manual `workflow_dispatch`, or PRs labeled `run-e2e`: full packaged build including frontends (`mvn -B -Pexamples verify -DskipTests`) followed by real Nginx TLS single-system and dual-system E2E smoke tests (`proxy.test.cjs` and `dual-system.test.cjs`).

Lifecycle tests require JDK 17, Maven, and Node on PATH. Maven runs offline, so complete a normal build first to cache plugins. Windows tests BAT/PowerShell by default; Linux tests Bash. To also test Git Bash on Windows, set `BAOSYS_TEST_BASH` to the full path of `bash.exe`. Fixtures use isolated directories with spaces under `.run/lifecycle-tests/` and are removed afterwards.

Artifacts:

- `baosys-manager/baosys-manager-service/target/baosys-manager.jar`
- `baosys-manager-web/target/baosys-manager-web.jar`

Deploy each application with `java -jar <application-jar-path>`. The Web JAR includes frontend resources, so Vite is not required. For local packaged execution, restore `MANAGER_PUBLIC_ORIGIN=http://localhost:8080`. For production, use the browser's actual HTTPS origin. The shared-login cookies are currently HttpOnly and SameSite=Lax without `Secure` (evolution task T04 remains intentionally skipped for test-node deployments; production HTTPS deployments must add a configurable `Secure` cookie attribute and enable it explicitly). Both processes must use the same issuer and reachable JWKS URLs. In containers, use actual network addresses for the database, Service, and JWKS.

The first deployment runs only V1. After deployment, add V2 and subsequent migrations for schema changes; do not modify an executed V1.

## Scheduled cleanup and troubleshooting

V1 creates `cleanup_inactive_user_login_sessions()` but does not schedule it. To clean up expired sessions, schedule `SELECT manager.cleanup_inactive_user_login_sessions();` every five minutes, replacing the schema if customized. For pg_cron, see the [scheduler script](../baosys-manager/baosys-manager-service/src/main/resources/db/scheduler/pg_cron_user_login_cleanup.sql); install and enable the extension first. Scheduling uses the database scheduler's time zone. Each call handles at most 100 accounts, locks accounts first, and skips busy ones. Adjust frequency to match the backlog. Function and pg_cron job names retain compatibility, but cleanup no longer deletes sessions simply because they have not been updated for one day.

| Symptom | Check |
|---|---|
| Service fails to start | Database connection, JWK file, encoded client secret, and administrator password |
| Login or refresh returns 403 | Whether the gateway CSRF cookie and header match when CSRF is enabled |
| API returns 401 | Issuer consistency, JWKS reachability, cookies, and token expiry |
| Signed-in user receives 403 from a management API | Whether the account has both MGR and the required API permission |
| Gateway cannot connect downstream | Whether Service is running and MANAGER_SERVICE_URL is correct |
| Integration tests cannot find Docker | Start Docker Desktop and confirm docker version can connect to the server |
| Old code still runs after shared-module edits | Run install again from the root and restart services |

Stop the local database container with `docker stop baosys-postgres`; resume it with `docker start baosys-postgres`.

Browser tests use an installed Edge browser locally and Chromium in CI by default. Elsewhere, set `PLAYWRIGHT_CHANNEL=chromium` and run `npx playwright install chromium` in the UI directory. Tests start an independent Vite server on local port 5178 and cover real cookies, Web Locks, cross-tab notifications, and automatic retries using mocked APIs. They do not replace backend PostgreSQL integration tests or real Nginx/dual-system E2E smoke tests. Production coordination depends on same-origin access and browser capabilities; without Web Locks or usable storage, coordination is limited to one page.

Production navigation tests also build default and explicit Manager address variants under `.run/manager-navigation/`. Browser request interception serves the same default bundle at two test domains to verify Hash login returns, repeated sign-out, and nested return URLs. These tests use real frontend artifacts with mocked APIs; they do not validate real TLS, Nginx, or backend authentication.

`tests/request-contract.spec.js` exercises the same request layer for HTTP/business failures, malformed responses, timeouts, network failures, 401 retries and compatibility with the existing error constructor. Authentication tests also verify that account-change and login-expiry errors retain their types; page tests check that a failure is displayed once.

`tests/session-state.spec.js` covers initial restoration, retry after 503/network/403 failures on tab return, confirmed expiry, atomic user/catalog publication, same-origin login changes and cookie changes on another port of the same host. `tests/list-request-order.spec.js` controls response order to verify current-filter data, errors, loading and disposal. The cross-port case uses real browser cookies, separate localStorage and an explicit visibilitychange event with mocked APIs; it does not validate cross-port refresh locks or a complete second subsystem.

## Path-based deployment and subsystem integration

The packaged Manager entry point is `http://localhost:8080/baosys-manager/`. When switching from Vite to packaged execution, also restore `MANAGER_UI_URL_SUFFIX=8080/baosys-manager/`. Web adds a missing trailing slash while preserving query parameters.

Manager derives its login/sign-out base from the current origin and Vite base by default, so one default bundle can run on different hosts at the same path. Set `VITE_MANAGER_UI_BASE_URL` before building only when a fixed Manager address is required. Java runtime variables cannot change that override, and the frontend does not update Service's catalog or origin settings.

Production settings: `BASE_URL=https://example.com`, `MANAGER_PUBLIC_ORIGIN=https://example.com`, `MANAGER_UI_URL_SUFFIX=/baosys-manager/`, `CAT_UI_URL_SUFFIX=/baosys-xxxx/`. Prefixes and suffixes are concatenated literally. Restart Service after changes. The old `CAT_UI_BASE_URL` and `VITE_MANAGER_ORIGIN` are no longer used.

The topology is browser → Nginx (TLS) → Manager Web or Manager Service. Business APIs pass through Web's Gateway; OAuth2/OIDC endpoints go directly to Service. Shared login continues to use the Vue login page and HttpOnly cookies. Gateway OAuth login remains disabled.

### Routes

Include [nginx-path-routing.conf](nginx-path-routing.conf) in the public domain's TLS `server` block and replace the upstream addresses. Supply certificates, server names and the default virtual host in deployment configuration. Keep ports 8080/9090 accessible only to trusted proxies or internal callers.

For `JWT_ISSUER=https://example.com/baosys-manager` and the default context:

| Public path | Upstream handling |
|---|---|
| `/baosys-manager/oauth2/**` | Service, unchanged; includes authorize, token, jwks, revoke and introspect |
| `/baosys-manager/.well-known/openid-configuration` | Service, unchanged; OIDC Discovery |
| `/.well-known/oauth-authorization-server/baosys-manager` | Service, rewritten to `/baosys-manager/.well-known/oauth-authorization-server`; OAuth Metadata |
| `/baosys-manager/userinfo` | Service, exact match |
| `/baosys-manager/connect/logout` | Service, exact match |
| `/api/baosys-manager/**` | Web, unchanged; Gateway strips `/api` |
| Other `/baosys-manager/**` paths | Web, UI prefix stripped |

OIDC appends its discovery suffix to the issuer; OAuth Metadata places the issuer path after the well-known suffix. Bare root `/.well-known/openid-configuration` and `/.well-known/oauth-authorization-server` are not discovery URLs for this deployment. Do not proxy the entire Service context publicly. Update the routes when changing the context or issuer path.

### Runtime configuration and forwarding

| Setting | Service | Web |
|---|---|---|
| `JWT_ISSUER` | `https://example.com/baosys-manager` | Same as Service |
| `JWT_JWK_SET_URI` | `http://127.0.0.1:9090/baosys-manager/oauth2/jwks` | Same, or an internal address reachable from Web |
| `MANAGER_PUBLIC_ORIGIN` | `https://example.com` | — |
| `BASE_URL` | `https://example.com` | — |
| `MANAGER_UI_URL_SUFFIX` | `/baosys-manager/` | — |
| `MANAGER_FORWARD_HEADERS_STRATEGY` | `framework` (local default: `none`) | Not read by Web; keep `none` |
| `GATEWAY_TRUSTED_PROXIES` | — | Exact Java regex matching Nginx's connection source IP as seen by Web |
| `MANAGER_SERVICE_URL` | — | `http://127.0.0.1:9090`, or an internal Service address |

Tokens, discovery documents and clients use the public issuer. Internal validators may fetch public keys directly from Service, without routing through the public entry point. Service loads private signing material separately through `JWT_JWK_SET_LOCATION`.

`MANAGER_FORWARD_HEADERS_STRATEGY` affects only Service, so it can share the startup scripts' environment with `GATEWAY_TRUSTED_PROXIES`. Do not inject the generic `SERVER_FORWARD_HEADERS_STRATEGY=framework` into both processes: it would override Web's strategy and remove headers needed downstream.

Nginx overwrites `X-Forwarded-For/Host/Proto/Port` and clears client-supplied `Forwarded`, `X-Forwarded-Prefix` and `X-Forwarded-Ssl`. All locations inherit the same set. Adding a `proxy_set_header` inside a location replaces the entire inherited set, so repeat all headers there if necessary. The template assumes Nginx listens on the public port; when an extra port mapping exists, set `X-Forwarded-Port` to the actual public port.

With the pinned **Spring Cloud Gateway 4.3.3**:

- Service uses Spring's `ForwardedHeaderFilter` and accepts requests only from its trusted network.
- Web keeps `server.forward-headers-strategy=none`. A nonempty `GATEWAY_TRUSTED_PROXIES` enables Gateway's own Netty customizer, which checks the connecting peer before restoring the inbound address. Do not additionally enable Boot's `native` or `framework` parser.
- Gateway's outbound `forwarded` and `x-forwarded` generators are disabled. Nginx's sanitized headers remain available to Service, without duplicate parsing, removal or an extra `/api` context prefix generated from `StripPrefix`.

For Nginx connecting over IPv4 loopback, use `GATEWAY_TRUSTED_PROXIES=127\.0\.0\.1`. In containers, match the actual proxy source IP seen by Web; use explicit regex alternatives for multiple addresses. The default is empty, never `.*`. This controls header interpretation, not network access.

These choices were checked against the [Gateway 4.3.3 implementation](https://github.com/spring-cloud/spring-cloud-gateway/blob/v4.3.3/spring-cloud-gateway-server/src/main/java/org/springframework/cloud/gateway/config/GatewayAutoConfiguration.java). Recheck both the inbound customizer and outbound filters on upgrades. See also [Boot 3.5 proxy configuration](https://docs.spring.io/spring-boot/3.5/how-to/webserver.html#howto.webserver.use-behind-a-proxy-server) and [Nginx header inheritance](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_set_header).

### Independent OAuth clients

Register a separate client for each third-party application; do not reuse the shared-login `baosys-web` identity. Load an external Service configuration using `SPRING_CONFIG_ADDITIONAL_LOCATION=file:./clients.yml`, with the encoded secret supplied by the deployment:

```yaml
spring:
  security:
    oauth2:
      authorizationserver:
        client:
          partner:
            registration:
              client-id: partner
              client-secret: ${PARTNER_CLIENT_SECRET_HASH}
              client-authentication-methods: [client_secret_basic]
              authorization-grant-types: [authorization_code, refresh_token]
              redirect-uris: [https://partner.example.net/oauth/callback]
              post-logout-redirect-uris: [https://partner.example.net/signed-out]
              scopes: [openid, profile]
            require-proof-key: true
            require-authorization-consent: false
```

Read endpoints from public Discovery, send `state`, PKCE S256 and OIDC `nonce`, and exchange the code on the client's server using its own secret. The authorization server globally requires PKCE `S256` on all authorization-code requests (rejecting missing PKCE and `plain`). Encoded secrets use Spring formats such as `{bcrypt}…`; consent requirements depend on the integration. Dynamic client registration remains disabled, and internal gateways do not need Gateway OAuth login enabled. When a gateway explicitly opts into `baosys.browser-oauth2.enabled=true`, it automatically attaches PKCE `S256` and restricts resource-server authentication to explicit `Authorization` headers and its own OAuth2 WebSession, without falling back to the shared `BAOSYS_ACCESS_TOKEN` cookie.

An unauthenticated authorization request goes to the public Vue login page. Shared login returns to this platform's exact authorization endpoint, which validates the registered `redirect_uri` before redirecting to the third-party domain. Shared-login return URLs retain their same-host restriction; cross-origin OAuth callbacks do not require cross-domain cookies.

Use the OAuth Access Token for UserInfo. OIDC logout uses the current authorization's ID Token and a registered `post_logout_redirect_uri`; replace the saved ID Token when refresh returns a new one. OIDC logout and platform shared logout have distinct lifecycles: an OIDC callback does not establish that the platform's shared cookies were cleared.

### Reproducible integration test

Requires JDK 17, Maven 3.9+, Node 22.4+, Docker, installed UI dependencies, and Edge (or an installed Chromium selected through `PLAYWRIGHT_CHANNEL=chromium`). From the repository root:

```sh
docker pull nginx:1.28-alpine
docker pull postgres:17-alpine
# 1. Single-system reverse proxy + TLS + OAuth 2.1/OIDC E2E smoke
mvn -pl baosys-manager/baosys-manager-service,baosys-manager-web -am package -DskipTests
node --test scripts/tests/proxy.test.cjs
# 2. Dual-system (Manager + DEMO Notes, dual-gateway CSRF, same-origin multi-tab refresh/switch/logout) E2E smoke
mvn -Pexamples verify -DskipTests
node --test scripts/tests/dual-system.test.cjs
```

Both [proxy.test.cjs](../scripts/tests/proxy.test.cjs) and [dual-system.test.cjs](../scripts/tests/dual-system.test.cjs) launch isolated PostgreSQL 17, real Nginx 1.28 TLS, real packaged JARs, and a browser. They generate temporary signing material and self-signed certificates using `.test` domains without changing hosts files or global certificate trust. Logs and temporary files remain under `.run/proxy-tests/` and `.run/dual-system-tests/`; containers and processes are removed on exit.

The [Gateway forwarding regression](../baosys-manager-web/src/test/java/baosys/managerweb/security/GatewayForwardingIntegrationTest.java) uses real Netty connections to check inbound HTTPS host/port and client-address restoration, unchanged single-valued downstream headers without an added `/api` prefix, and local HTTP requests without proxy headers.

The proxy script also builds `tests/request-harness.html` into a separate temporary directory served by the test Nginx. A real duplicate-account request checks that the frontend `RequestError` retains the business code and trace ID from the backend's HTTP 409 response. This test page is never included in the normal `dist/` or Web package.

If the OAuth browser case fails, it reports the current URL, page JavaScript errors and body text, and saves `oauth-failure.zip` in that run's temporary directory for the Playwright trace viewer. Failed cases are not automatically retried.

Coverage includes public Discovery/JWKS, spoofed forwarding headers, shared login/logout, PKCE S256 authorization code exchange and refresh, cross-origin callback, UserInfo, OIDC logout, shared-login return URL restrictions, and full Manager + `DEMO` Notes dual-system entry/operation permissions, stable `account_id`, dual-gateway CSRF isolation, same-origin multi-tab concurrent refresh, and unified sign-out. Explicit HTTPS cookie `Secure` configuration (evolution task T04) remains skipped for test-node deployments; passing proxy tests does not constitute cookie `Secure`-attribute acceptance.

### Subsystem integration

Gateway CSRF is controlled by `spring.security.gateway.csrf-enabled`, defaulting to `false`. Set `CSRF_ENABLED=true` to enable it in each gateway. When disabled, no CSRF validation or CSRF cookie is applied; the token endpoint returns `{"enabled":false}` and the UI skips the CSRF header. When enabled, existing token validation and Bearer exemptions apply.

Other subsystems need their own Vite base, Router base, and static-host prefix, and must set `VITE_MANAGER_UI_BASE_URL=https://example.com/baosys-manager/` at build time. Each gateway must configure `spring.security.gateway.csrf-path=/api/baosys-xxxx/csrf` and a distinct `spring.security.gateway.csrf-cookie-name=BAOSYS-APP-XSRF-TOKEN`. When calling `createRequests`, point `csrfPath` to the subsystem's own gateway and `authCsrfPath` to Manager's `/api/baosys-manager/csrf` for `/browser-auth/refresh`.

The shared security module automatically permits each gateway's exact CSRF path, and the controller handles it locally at the gateway. CSRF cookies are HttpOnly with Path=/ and distinct names per gateway. Authentication cookie sharing and the Refresh Cookie path remain unchanged.

Local applications on different ports share cookies, but not localStorage, BroadcastChannel, or Web Locks; this does not provide cross-port refresh coordination and no cross-port bridge is added. The repository includes a runnable minimal second subsystem in [examples/notes/](../examples/notes/README.md) (system code `DEMO`, enabled only via `-Pexamples` and excluded from the default catalog and default startup group), demonstrating API, Service, Web, UI, dual-system Nginx routing, and real dual-system E2E verification. Production integrations should still complete acceptance testing against their actual domains, proxy topology, and catalog.

Base error codes, trace IDs and bounded executors live in baosys-common. WebFlux error handling and tracing live in baosys-common-gateway; Servlet error handling, tracing and MVC async configuration live in baosys-common-resource. Generic errors now use VALIDATION_ERROR, UNAUTHORIZED, FORBIDDEN and INTERNAL_ERROR (see [component reference](../baosys-common/README.md)); domain-specific codes and OAuth2/OIDC protocol responses are preserved. Trace IDs flow through gateway forwarding, Servlet dispatch, Reactor Context and managed tasks. The executor setting shutdown-timeout-seconds controls the grace wait and a second wait after interruption. MVC Callable uses common.mvc.async-executor.*. Forced process termination cannot guarantee cleanup.

See [shared infrastructure](shared-infrastructure.en.md) for SPA hosting, the frontend package, Logback fragments, build and operations defaults, and storage JSON serialization compatibility.
