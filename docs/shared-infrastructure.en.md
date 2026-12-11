# Shared infrastructure

[中文](shared-infrastructure.md)

Base utilities, password encoding, logging and operations resources live in `baosys-common`. WebFlux, SPA hosting and gateway security live in `baosys-common-gateway`; MVC and resource-server security live in `baosys-common-resource`. HTTP models remain in `baosys-common-api`; `baosys-common-security-core` remains separate.
Frontend implementations live in `baosys-common-ui`, consumed by Manager UI and the minimal second-subsystem example `examples/notes/baosys-notes-ui` as the local npm package `@baosys/common-ui`.

## Stable account identity

Access JWT `sub` remains the login record ID; `account_id` identifies the stable account. Shared login, OAuth authorization code exchange, and refresh all issue it from the account read within Manager's transaction. Signing in again or using another device retains the same account ID. The claim is a decimal string from `1` to `9223372036854775807`; signs, leading zeros, whitespace, and numeric claim types are rejected. JavaScript consumers keep the string instead of converting it with `Number()`. Existing HTTP DTO ID types remain unchanged.

For ownership, creator identity, or auditing, explicitly call common-resource's [`JwtAccountId.require(jwt)`](../baosys-common-resource/src/main/java/baosys/common/resource/security/JwtAccountId.java). It returns a `long` suitable for BIGINT storage. Supply a `Jwt` whose signature and standard claims have already been validated by the resource server. The helper performs no signature verification, session lookup, or authorization, and never takes identity from request parameters.

```java
@PostMapping
public ApiResponse<Void> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateRecord request) {
    long ownerId = JwtAccountId.require(jwt);
    jdbc.update("INSERT INTO identity_example_record(owner_id, body) VALUES (?, ?)", ownerId, request.body());
    return ApiResponse.success(TraceIds.current());
}
```

The complete [executable ownership example](../baosys-manager/baosys-manager-service/src/test/java/baosys/example/AccountOwnedRecordController.java) writes to its own table and filters reads by the same account ID, without querying Manager's account or session tables. The [identity integration test](../baosys-manager/baosys-manager-service/src/test/java/baosys/manager/app/controllers/AccountIdentityIntegrationTest.java) uses real PostgreSQL and signed tokens to verify writes, reads after signing in again, account isolation, and legacy-token refresh. The test-only example is excluded from production JARs; for the runnable minimal second subsystem, see [examples/notes/](../examples/notes/README.md) (built optionally via `-Pexamples`). Applications still configure operation permissions as needed.

A missing or invalid `account_id` raises `InvalidBearerTokenException`. Shared error handling returns HTTP 401, `UNAUTHORIZED`, and a `WWW-Authenticate: Bearer ... error="invalid_token"` challenge whose description requests refresh or sign-in. The helper never falls back to `sub`. `JwtTokenValidators` does not globally require the new claim, so existing Manager endpoints remain compatible with legacy tokens. `/users/me`, auditing operations, and session management continue resolving accounts through login records and checking revocation. Offline JWT consumers do not gain immediate revocation checks.

Upgrade the issuer before enabling account-aware business endpoints. Existing shared-login and OAuth refresh tokens can obtain a new Access JWT containing `account_id`; sign in again if refresh is no longer valid. Custom issuance code must supply a verified account ID to `TokenIssuer.AccessTokenSubject`; there is no compatibility constructor that derives it from `sub`. MVC resource services read this claim via `JwtAccountId` in `common-resource`. The account `sub` semantics of OIDC ID Tokens remain unchanged.

## SPA hosting

Manager Web uses the shared `SpaWebAutoConfiguration`. Enable it with `baosys.spa.enabled=true`.
Set `baosys.spa.base-path` to `/baosys-manager`, and
`baosys.spa.resource-location` to `classpath:/static/` (the default) or a `file:/` directory.
The prefix must be an absolute, non-root path without a trailing slash. Resource directories get a trailing slash automatically.
The entry document is `index.html` in that directory.

Both prefixed requests and proxy-stripped root requests are supported. A missing trailing slash gets a 308 redirect preserving the raw query.
`baosys.spa.fallback.enabled` defaults to `false` (Hash mode, no client-route fallback). When enabled, GET/HEAD HTML requests without a filename extension fall back to the entry document while always excluding `api`, `actuator`, `assets`, `oauth2`, `login/oauth2`, `logout`, and `csrf`; additional exclusions can be configured via `baosys.spa.fallback.excluded-paths` (segment match) and `baosys.spa.fallback.excluded-prefixes` (prefix match).
Changing the hosting prefix still requires matching Vite/Router bases, proxy rules and login return URLs.

## Logging

`baosys/operations.yml` configures `logging.config=classpath:baosys/logging/logback-spring.xml` (which includes `baosys/logging/logback-common.xml`), so applications do not need to duplicate `logback-spring.xml`.
Defaults remain INFO, console and UTF-8 file output, MDC traceId, and rolling file policy.
Use `logging.file.*`, `logging.level.*` and `logging.logback.rollingpolicy.*` for overrides.
If an application needs custom Logback configuration, provide its own `logback-spring.xml` (including `baosys/logging/logback-common.xml`) and override `logging.config` in a later `---` document.

## Frontend requests and authentication

The shared authCoordinator owns account versions, page-local queues, Web Locks, cross-tab notifications and refresh coalescing.
`createRequests` owns CSRF acquisition, account-version checks, at most one recovery retry after a 401,
response unwrapping and `RequestError` conversion. Applications use `ApiResponse<T>`; `ApiResult` was removed.

`RequestError` retains `message`, HTTP `status`, and optional server-provided `code` and `traceId`. Business failures returned with HTTP 200 retain that status too. Non-JSON, empty or malformed responses produce guarded failures; timeouts and network failures do not invent an HTTP status or business code. The existing two-argument constructor remains compatible; an optional third `{ code, traceId }` argument supplies metadata. Pages handle business codes and display trace IDs as needed; the request layer does not show messages or report telemetry.

The internal authentication channel preserves Axios HTTP errors for refresh decisions, with normalization at the application boundary. `AccountChangedError`, `LoginExpiredError` and existing `RequestError` instances pass through unchanged, preserving their meaning and avoiding repeated wrapping.

Applications provide `csrfPath` (and optionally `authCsrfPath`, defaulting to `csrfPath`) and `recoverSession`: Manager shares one gateway for business and refresh calls, while other subsystems point `csrfPath` to their own gateway and `authCsrfPath` to Manager's `/api/baosys-manager/csrf` for `/browser-auth/refresh`.
Manager's `authPrefix` excludes authentication endpoints from automatic retries. Login/logout use a separate request channel,
with CSRF protection and coordinated authentication operations. Credentials are never stored in browser storage.

`createRequests` returns `invalidate()` to invalidate ordinary requests during identity checks or session clearing, including CSRF waits, late responses and 401 recovery retries. `recoverSession(sent, assertActive)` calls `assertActive()` before sending refresh and after its response, before publishing refresh or expiry. This prevents old recovery work from changing a newly checked identity; it does not undo operations already sent to the server.

Manager's store distinguishes checking, ready, recoverable error and confirmed expiry, publishing the user and catalog as one in-memory snapshot. An old snapshot is display-only during rechecks or failures. The protected layout uses `PageState` for retry and mounts business pages only after confirming identity and route permissions. The two management lists use `useLatestRequest` to ignore out-of-order and disposed responses. See the [frontend conventions](frontend-conventions.md#认证-store-与角色边界) for integration details.

The package exports TypeScript sources and has no publishing step. Each consuming UI's `.npmrc` sets `install-links=true`,
so the local package is packed into that UI's `node_modules`; the application supplies Axios.
After editing the common package, run `npm ci` in each consuming UI (`baosys-manager-ui`, `examples/notes/baosys-notes-ui`) to refresh installed copies.
Update the corresponding lockfiles when changing dependencies; do not edit them manually.
Vite explicitly prebundles the shared entries and automatically imported Arco style entries, preventing dependency optimization from reloading a live session when a lazy page is first visited. Browser tests run serially within each application and must also pass with a cold cache rather than relying on reruns.

## Build

The root POM manages Node `v22.4.0`, npm `10.8.1`, `frontend-maven-plugin 1.15.1` and its executions, aligned with frontend `engines.node` (`>=22.4.0`) and CI.
Manager Web (and `examples/notes/baosys-notes-web` under `-Pexamples`) supplies `ui.path` and activates the plugin. It runs `npm ci --no-audit --no-fund` followed by `npm run build`.
UI/npm modules are outside the Maven reactor; preserve their relative repository layout.
`-Dskip.frontend=true` skips frontend installation/build and should not be used for release builds.
Backend modules using Mockito bind `byte-buddy-agent` portably via `maven-dependency-plugin:properties` managed by the root POM, without hard-coded local cache paths.

The root POM provides application artifact collection through `pluginManagement`. Runnable applications opt in under `build/plugins`, alongside their Spring Boot packaging plugin; libraries do not enable it:

```xml
<plugin>
  <artifactId>maven-antrun-plugin</artifactId>
</plugin>
```

`verify` copies `${project.build.finalName}.jar` into the root `out/`; `clean` deletes only that matching file, without scanning or deleting other contents. Application `finalName` values must be unique. New applications need no artifact whitelist change; register their Maven module relationships as usual. Select the local application group explicitly as described in [Setup and deployment](development.en.md). Runtime files live in `.run/`, whose keys and logs are outside the build cleanup lifecycle.

## Operations

Shared configuration baselines are layered by module and composed via nested `spring.config.import`:
- `baosys-common`: `classpath:baosys/operations.yml` (graceful shutdown, default `logging.config`, health/metrics defaults)
- `baosys-common-security-core`: `classpath:baosys/jwt.yml` (single source of truth for JWT verification defaults)
- `baosys-common-gateway`: `classpath:baosys/gateway.yml` (imports `operations.yml` + `jwt.yml`, plus gateway forwarded-header, cache, SPA, CSRF toggle, and probe defaults)
- `baosys-common-resource`: `classpath:baosys/resource.yml` (imports `operations.yml` + `jwt.yml`, plus resource-server probe defaults)

Gateways therefore import only `classpath:baosys/gateway.yml`, and resource services import only `classpath:baosys/resource.yml`.
Imports override values in the importing YAML document. Put application overrides in a later `---` document,
a profile or environment variables; Manager Web uses a later document for its expanded `permit-all-paths` (including shared browser login) and its additional gateway endpoint, and Manager Service uses a later document for its expanded `permit-all-paths` (including Swagger), while each gateway declares its own `csrf-path`, `csrf-cookie-name`, `access-rules`, `routes`, and `spa.base-path`.
Web services shut down gracefully; `SHUTDOWN_TIMEOUT` defaults to `20s` per Spring shutdown phase.
The baseline exposes health/info/metrics, hides health details, enables liveness/readiness and tags metrics with the application name.

Gateway probe paths are `/actuator/health/liveness` and `/actuator/health/readiness`.
Servlet services prepend their context path, for example `/baosys-manager/actuator/health/readiness`.
Health and info are public; other `/actuator/**` paths do not require system management permission, while non-public endpoints still require authentication. Gateways support explicit Bearer authentication.
Manager Web additionally retains the read-only gateway endpoint. Do not add metrics to permit-all-paths.

Default probes reflect Spring availability, not the correctness of all external dependencies or business tasks.
Executor `shutdown-timeout-seconds` is separate from Spring's phase timeout and can involve a second wait after interruption.
Forced process termination cannot guarantee cleanup. Existing ports and environment names remain compatible.

## Verification

Run `mvn verify -Pintegration-tests` at the root for frontend install/build, default backend tests, Manager gateway tests and PostgreSQL integration tests, and run `node scripts/check-dependency-isolation.cjs --examples` to verify runtime dependency boundaries.
Docker is required for database tests; local HTTP tests need loopback ports.
Run `npm run test:browser` in Manager UI for the mocked-API browser suite; tests default to Edge locally and Chromium in CI, overridable via `PLAYWRIGHT_CHANNEL`. For real packaged Nginx TLS single-system and dual-system E2E verification, see [Setup and deployment](development.en.md#reproducible-integration-test).
Backend tests cover custom SPA resources and route exclusions, shared logging/operations imports, and management endpoint authorization.
