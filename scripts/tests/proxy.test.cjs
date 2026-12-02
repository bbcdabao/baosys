const assert = require('node:assert/strict');
const { spawn, spawnSync } = require('node:child_process');
const { createHash, generateKeyPairSync, randomUUID } = require('node:crypto');
const fs = require('node:fs');
const http = require('node:http');
const https = require('node:https');
const net = require('node:net');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { before, after, test } = require('node:test');
const { chromium, expect } = require('../../baosys-manager-ui/node_modules/@playwright/test');

// Real packaged applications + isolated PostgreSQL + the checked-in Nginx routes.
// Run after `mvn -pl baosys-manager/baosys-manager-service,baosys-manager-web -am package -DskipTests`.
const root = path.resolve(__dirname, '../..');
const artifacts = path.join(root, '.run', 'proxy-tests');
fs.mkdirSync(artifacts, { recursive: true });
const directory = fs.mkdtempSync(path.join(artifacts, 'run-'));
const runId = `baosys-proxy-${randomUUID().slice(0, 8)}`;
const containers = [];
const processes = [];
const secret = 'proxy-client-secret';
const password = 'ProxyAdmin123!test';
const clientId = 'external-test';
const maliciousHeaders = {
    Forwarded: 'for=203.0.113.23;host=attacker.invalid;proto=http',
    'X-Forwarded-For': '203.0.113.23',
    'X-Forwarded-Host': 'attacker.invalid',
    'X-Forwarded-Proto': 'http',
    'X-Forwarded-Port': '81',
    'X-Forwarded-Prefix': '/injected',
    'X-Forwarded-Ssl': 'off',
};
let browser, probe, origin, clientOrigin, issuer, callback, publicPort;
let requestHarnessBundle;

function command(executable, args) {
    const result = spawnSync(executable, args, {
        cwd: root, encoding: 'utf8', windowsHide: true, timeout: 60_000,
    });
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stdout + result.stderr);
    return result.stdout.trim();
}

function startJava(name, jar, env) {
    assert.ok(fs.existsSync(path.join(root, jar)), `Build ${jar} first`);
    const environment = { ...process.env, ...env };
    // Exercise each application's configured strategy, not a shared shell override.
    delete environment.SERVER_FORWARD_HEADERS_STRATEGY;
    const log = fs.openSync(path.join(directory, `${name}.log`), 'w');
    const child = spawn('java', ['-jar', path.join(root, jar)], {
        cwd: directory, env: environment, windowsHide: true,
        stdio: ['ignore', log, log],
    });
    fs.closeSync(log);
    processes.push(child);
    child.on('error', error => { child.launchError = error; });
}

async function until(check, description) {
    const deadline = Date.now() + 120_000;
    while (Date.now() < deadline) {
        for (const child of processes) {
            assert.ifError(child.launchError);
            assert.equal(child.exitCode, null, `${description}: Java exited; logs in ${directory}`);
        }
        try { if (await check()) return; } catch (error) {
            if (!['ECONNREFUSED', 'ECONNRESET', 'ETIMEDOUT'].includes(error.code)) throw error;
        }
        await new Promise(resolve => setTimeout(resolve, 500));
    }
    assert.fail(`Timed out: ${description}; logs in ${directory}`);
}

async function freePorts(count) {
    const servers = [];
    try {
        for (let index = 0; index < count; index++) {
            const server = net.createServer();
            await new Promise(resolve => server.listen(0, '0.0.0.0', resolve));
            servers.push(server);
        }
        return servers.map(server => server.address().port);
    } finally {
        await Promise.all(servers.map(server => new Promise(resolve => server.close(resolve))));
    }
}

function request(url, { method = 'GET', headers = {}, body } = {}) {
    const target = new URL(url, origin);
    const transport = target.protocol === 'https:' ? https : http;
    return new Promise((resolve, reject) => {
        const req = transport.request({
            hostname: '127.0.0.1', port: target.port, servername: target.hostname,
            path: target.pathname + target.search, method, rejectUnauthorized: false,
            headers: { Host: target.host, ...headers }, timeout: 5000,
        }, res => {
            let text = '';
            res.setEncoding('utf8');
            res.on('data', chunk => { text += chunk; });
            res.on('end', () => resolve({ status: res.statusCode, headers: res.headers, text }));
        });
        req.on('error', reject);
        req.on('timeout', () => req.destroy(Object.assign(new Error('Request timeout'), { code: 'ETIMEDOUT' })));
        req.end(body);
    });
}

function json(response, status = 200) {
    assert.equal(response.status, status, response.text);
    assert.match(response.headers['content-type'], /application\/json/);
    return JSON.parse(response.text);
}

function token(parameters) {
    return request(`${issuer}/oauth2/token`, {
        method: 'POST', headers: {
            Authorization: `Basic ${Buffer.from(`${clientId}:${secret}`).toString('base64')}`,
            'Content-Type': 'application/x-www-form-urlencoded',
        }, body: new URLSearchParams(parameters).toString(),
    });
}

async function login(page) {
    await page.locator('input[autocomplete="username"]').fill('admin');
    await page.locator('input[autocomplete="current-password"]').fill(password);
    await page.locator('button[type="submit"]').click();
}

before(async () => {
    console.log(`Proxy regression artifacts: ${directory}`);
    // A separate test-only bundle exposes the real frontend API contract over TLS.
    // It is never copied into the application's dist or packaged Web resources.
    const { build } = await import('../../baosys-manager-ui/node_modules/vite/dist/node/index.js');
    await build({
        root: path.join(root, 'baosys-manager-ui'), base: '/__request-harness/', logLevel: 'error',
        build: { outDir: path.join(directory, 'request-harness'), emptyOutDir: false,
            rollupOptions: { input: path.join(root, 'baosys-manager-ui/tests/request-harness.html') } },
    });
    const harnessAssets = path.join(directory, 'request-harness', 'assets');
    const harnessScripts = fs.readdirSync(harnessAssets).filter(file => /^request-harness-.*\.js$/.test(file));
    assert.equal(harnessScripts.length, 1, 'Expected one built request harness script');
    requestHarnessBundle = fs.readFileSync(path.join(harnessAssets, harnessScripts[0]), 'utf8');
    const [servicePort, gatewayPort, tlsPort] = await freePorts(3);
    publicPort = tlsPort;
    origin = `https://manager.baosys.test:${publicPort}`;
    clientOrigin = `https://client.baosys.test:${publicPort}`;
    issuer = `${origin}/baosys-manager`;
    callback = `${clientOrigin}/callback`;
    const key = generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ format: 'jwk' });
    fs.writeFileSync(path.join(directory, 'jwks.json'), JSON.stringify({
        keys: [{ ...key, kid: runId, alg: 'RS256', use: 'sig' }],
    }));
    command('keytool', ['-genkeypair', '-alias', 'test', '-keyalg', 'RSA', '-keysize', '2048',
        '-storetype', 'PKCS12', '-keystore', path.join(directory, 'tls.p12'),
        '-storepass', 'proxy-test', '-dname', 'CN=manager.baosys.test', '-validity', '2',
        '-ext', 'SAN=dns:manager.baosys.test,dns:client.baosys.test']);
    command('java', [path.join(__dirname, 'ExportTestCertificate.java'), directory]);

    // Learn the actual Docker-to-host peer, not a permissive subnet or .* trust rule.
    probe = http.createServer((req, res) => {
        res.setHeader('Content-Type', 'application/json');
        res.end(JSON.stringify({ peer: req.socket.remoteAddress, headers: req.headers }));
    });
    await new Promise(resolve => probe.listen(0, '0.0.0.0', resolve));
    const routes = fs.readFileSync(path.join(root, 'docs/nginx-path-routing.conf'), 'utf8')
        .replaceAll('127.0.0.1:9090', `host.docker.internal:${servicePort}`)
        .replaceAll('127.0.0.1:8080', `host.docker.internal:${gatewayPort}`);
    fs.writeFileSync(path.join(directory, 'routes.conf'), routes);
    fs.writeFileSync(path.join(directory, 'nginx.conf'), `
events {}
http {
    include /etc/nginx/mime.types;
    access_log off;
    server {
        listen ${publicPort} ssl;
        server_name manager.baosys.test;
        ssl_certificate /test/cert.pem;
        ssl_certificate_key /test/key.pem;
        include /test/routes.conf;
        location = /__proxy_probe { proxy_pass http://host.docker.internal:${probe.address().port}; }
        location /__request-harness/ { alias /test/request-harness/; }
    }
    server {
        listen ${publicPort} ssl;
        server_name client.baosys.test;
        ssl_certificate /test/cert.pem;
        ssl_certificate_key /test/key.pem;
        location = /callback { default_type text/html; return 200 '<h1>OAuth callback</h1>'; }
        location = /signed-out { default_type text/html; return 200 '<h1>OIDC signed out</h1>'; }
    }
}
`);
    containers.push(`${runId}-nginx`);
    command('docker', ['run', '-d', '--name', containers.at(-1),
        '--add-host', 'host.docker.internal:host-gateway',
        '-p', `127.0.0.1:${publicPort}:${publicPort}`,
        '--mount', `type=bind,source=${directory},target=/test,readonly`,
        'nginx:1.28-alpine', 'nginx', '-c', '/test/nginx.conf', '-g', 'daemon off;']);
    await until(async () => (await request('/__proxy_probe')).status === 200, 'Nginx');
    const proxyPeer = json(await request('/__proxy_probe')).peer;

    containers.push(`${runId}-postgres`);
    command('docker', ['run', '-d', '--name', containers.at(-1),
        '-p', '127.0.0.1::5432', '-e', 'POSTGRES_DB=baosys',
        '-e', 'POSTGRES_USER=baosys', '-e', 'POSTGRES_PASSWORD=proxy-test', 'postgres:17-alpine']);
    const dbPort = command('docker', ['port', containers.at(-1), '5432/tcp']).split(':').at(-1);
    await until(async () => {
        const result = spawnSync('docker', ['exec', containers.at(-1), 'pg_isready', '-U', 'baosys'],
            { encoding: 'utf8', windowsHide: true, timeout: 5000 });
        return result.status === 0;
    }, 'PostgreSQL');

    // An independently registered relying party; shared-login still uses baosys-web.
    const clientConfig = {
        spring: { security: { oauth2: { authorizationserver: { client: {
            external: {
                registration: {
                    'client-id': clientId, 'client-secret': `{noop}${secret}`,
                    'client-authentication-methods': ['client_secret_basic'],
                    'authorization-grant-types': ['authorization_code', 'refresh_token'],
                    'redirect-uris': [callback],
                    'post-logout-redirect-uris': [`${clientOrigin}/signed-out`], scopes: ['openid', 'profile'],
                }, 'require-proof-key': true, 'require-authorization-consent': false,
            },
        } } } } },
    };
    const common = {
        MANAGER_FORWARD_HEADERS_STRATEGY: 'framework',
        JWT_ISSUER: issuer,
        JWT_JWK_SET_URI: `http://127.0.0.1:${servicePort}/baosys-manager/oauth2/jwks`,
        MANAGER_PUBLIC_ORIGIN: origin, BASE_URL: origin, MANAGER_UI_URL_SUFFIX: '/baosys-manager/',
        LOG_PATH: path.join(directory, 'logs'),
    };
    startJava('service', 'baosys-manager/baosys-manager-service/target/baosys-manager.jar', {
        ...common, MANAGER_PORT: String(servicePort),
        DB_URL: `jdbc:postgresql://127.0.0.1:${dbPort}/baosys`, DB_USERNAME: 'baosys', DB_PASSWORD: 'proxy-test',
        JWT_JWK_SET_LOCATION: pathToFileURL(path.join(directory, 'jwks.json')).href,
        DEFAULT_ADMIN_ENABLED: 'true', DEFAULT_ADMIN_USERNAME: 'admin', DEFAULT_ADMIN_PASSWORD: password,
        SPRING_APPLICATION_JSON: JSON.stringify(clientConfig),
    });
    startJava('gateway', 'baosys-manager-web/target/baosys-manager-web.jar', {
        ...common, GATEWAY_PORT: String(gatewayPort),
        MANAGER_SERVICE_URL: `http://127.0.0.1:${servicePort}`,
        GATEWAY_TRUSTED_PROXIES: proxyPeer.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'),
    });
    await until(async () => (await request(`${issuer}/.well-known/openid-configuration`)).status === 200, 'Service');
    await until(async () => (await request('/baosys-manager/')).status === 200, 'Web');
    browser = await chromium.launch({
        channel: process.env.PLAYWRIGHT_CHANNEL || (process.env.CI ? 'chromium' : 'msedge'), headless: true,
        args: ['--no-proxy-server', '--host-resolver-rules=MAP manager.baosys.test 127.0.0.1, MAP client.baosys.test 127.0.0.1'],
    });
}, { timeout: 180_000 });

after(async () => {
    await browser?.close();
    for (const child of processes) {
        if (child.pid && child.exitCode === null) {
            const exited = new Promise(resolve => child.once('exit', resolve));
            child.kill();
            await exited;
        }
    }
    await new Promise(resolve => probe ? probe.close(resolve) : resolve());
    for (const container of containers.reverse()) command('docker', ['rm', '-f', '-v', container]);
});

test('Nginx overwrites client forwarding headers and preserves public host, scheme and port', async () => {
    const received = json(await request('/__proxy_probe', { headers: maliciousHeaders })).headers;
    assert.equal(received.forwarded, undefined);
    assert.equal(received['x-forwarded-prefix'], undefined);
    assert.equal(received['x-forwarded-ssl'], undefined);
    assert.equal(received['x-forwarded-host'], new URL(origin).host);
    assert.equal(received['x-forwarded-proto'], 'https');
    assert.equal(received['x-forwarded-port'], String(publicPort));
    assert.notEqual(received['x-forwarded-for'], '203.0.113.23');
});

test('both discovery documents and JWKS use reachable public protocol endpoints', async () => {
    for (const url of [`${issuer}/.well-known/openid-configuration`,
        `${origin}/.well-known/oauth-authorization-server/baosys-manager`]) {
        const metadata = json(await request(url, { headers: maliciousHeaders }));
        assert.equal(metadata.issuer, issuer);
        for (const field of ['authorization_endpoint', 'token_endpoint', 'jwks_uri',
            'revocation_endpoint', 'introspection_endpoint']) {
            assert.ok(metadata[field].startsWith(`${issuer}/oauth2/`), `${field}: ${metadata[field]}`);
        }
        const jwks = json(await request(metadata.jwks_uri));
        assert.equal(jwks.keys[0].kid, runId);
        assert.equal(jwks.keys[0].d, undefined);
        if (metadata.userinfo_endpoint) assert.equal(metadata.userinfo_endpoint, `${issuer}/userinfo`);
        if (metadata.end_session_endpoint) assert.equal(metadata.end_session_endpoint, `${issuer}/connect/logout`);
    }
    for (const endpoint of ['token', 'revoke', 'introspect']) {
        const response = await request(`${issuer}/oauth2/${endpoint}`, {
            method: 'POST', headers: { Accept: 'application/json',
                Authorization: `Basic ${Buffer.from('unknown:wrong').toString('base64')}` },
        });
        assert.ok([400, 401].includes(response.status), `${endpoint}: ${response.status}`);
        assert.equal(JSON.parse(response.text).error, 'invalid_client');
    }
});

test('shared login and logout stay on the public UI/API origin', { timeout: 30_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    try {
        const visited = [];
        context.on('request', req => visited.push(new URL(req.url())));
        const page = await context.newPage();
        await page.goto(`${issuer}/#/users-management`);
        await login(page);
        await expect(page).not.toHaveURL(/#\/login/);
        await expect(page.locator('input[autocomplete="username"]')).toBeHidden();
        const current = await page.evaluate(async () => (await fetch('/api/baosys-manager/v1/users/me')).status);
        assert.equal(current, 200);
        const logoutResponse = page.waitForResponse(response =>
            response.url() === `${origin}/api/baosys-manager/v1/browser-auth/logout` &&
            response.request().method() === 'POST');
        await page.goto(`${issuer}/#/sign-out`);
        assert.equal((await logoutResponse).status(), 200);
        await expect(page).toHaveURL(/#\/login/);
        await expect(page.locator('input[autocomplete="username"]')).toBeVisible();
        const loggedOut = await page.evaluate(async () => (await fetch('/api/baosys-manager/v1/users/me')).status);
        assert.equal(loggedOut, 401);
        assert.ok(visited.length > 5);
        assert.ok(visited.every(url => url.origin === origin), visited.map(url => url.origin).join(', '));
        assert.ok(visited.every(url => !url.pathname.startsWith('/baosys-manager/oauth2/')));
    } finally { await context.close(); }
});

test('authorization-code login reaches an independent cross-origin client, tokens, UserInfo and OIDC logout', { timeout: 45_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    await context.tracing.start({ screenshots: true, snapshots: true });
    const page = await context.newPage();
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    try {
        const visited = [];
        context.on('request', req => visited.push(new URL(req.url())));
        const verifier = 'a'.repeat(64);
        const params = new URLSearchParams({
            response_type: 'code', client_id: clientId, redirect_uri: callback, scope: 'openid profile',
            state: 'cross-origin-state', nonce: 'proxy-nonce', code_challenge_method: 'S256',
            code_challenge: createHash('sha256').update(verifier).digest('base64url'),
        });
        await page.goto(`${issuer}/oauth2/authorize?${params}`);
        await expect(page).toHaveURL(/#\/login\?redirect_url=/);
        await login(page);
        await expect(page.getByRole('heading', { name: 'OAuth callback' })).toBeVisible();
        const returned = new URL(page.url());
        assert.equal(returned.origin, clientOrigin);
        assert.equal(returned.searchParams.get('state'), 'cross-origin-state');
        assert.ok(returned.searchParams.get('code'));
        const tokens = json(await token({ grant_type: 'authorization_code',
            code: returned.searchParams.get('code'), redirect_uri: callback, code_verifier: verifier }));
        assert.ok(tokens.refresh_token);
        const claims = JSON.parse(Buffer.from(tokens.id_token.split('.')[1], 'base64url'));
        assert.equal(claims.iss, issuer);
        assert.equal(claims.nonce, 'proxy-nonce');
        assert.ok(claims.aud.includes(clientId));
        assert.equal(claims.account_id, undefined);
        const sharedCookie = (await context.cookies(origin)).find(cookie => cookie.name === 'BAOSYS_ACCESS_TOKEN');
        assert.ok(sharedCookie);
        const shared = JSON.parse(Buffer.from(sharedCookie.value.split('.')[1], 'base64url'));
        const access = JSON.parse(Buffer.from(tokens.access_token.split('.')[1], 'base64url'));
        assert.equal(typeof shared.account_id, 'string');
        assert.match(shared.account_id, /^[1-9][0-9]*$/);
        assert.equal(access.account_id, shared.account_id);
        assert.equal(access.account_id, claims.sub);
        assert.notEqual(access.sub, shared.sub);
        const userinfo = json(await request(`${issuer}/userinfo`, {
            headers: { Authorization: `Bearer ${tokens.access_token}` },
        }));
        assert.equal(userinfo.sub, claims.sub);
        const refreshed = json(await token({ grant_type: 'refresh_token', refresh_token: tokens.refresh_token }));
        const renewed = JSON.parse(Buffer.from(refreshed.access_token.split('.')[1], 'base64url'));
        assert.equal(renewed.account_id, access.account_id);
        assert.equal(renewed.sub, access.sub);

        const logout = new URLSearchParams({ id_token_hint: refreshed.id_token || tokens.id_token,
            post_logout_redirect_uri: `${clientOrigin}/signed-out`, state: 'logout-state' });
        await page.goto(`${issuer}/connect/logout?${logout}`);
        const confirm = page.getByRole('button', { name: /log out|logout/i });
        if (await confirm.isVisible()) await confirm.click();
        await expect(page.getByRole('heading', { name: 'OIDC signed out' }),
            await page.locator('body').innerText()).toBeVisible();
        assert.equal(new URL(page.url()).searchParams.get('state'), 'logout-state');
        assert.ok(visited.every(url => [origin, clientOrigin].includes(url.origin)));
    } catch (error) {
        console.error('OAuth browser failure:', { url: page.url(), errors,
            body: await page.locator('body').innerText() });
        await context.tracing.stop({ path: path.join(directory, 'oauth-failure.zip') });
        throw error;
    } finally { await context.close(); }
});

test('shared-login return URLs remain same-host constrained and management paths stay behind Gateway', async () => {
    const rejected = await request('/api/baosys-manager/v1/browser-auth/login', {
        method: 'POST', headers: { Origin: origin, 'Content-Type': 'application/json', ...maliciousHeaders },
        body: JSON.stringify({ username: 'admin', password, redirectUrl: `${clientOrigin}/callback` }),
    });
    assert.equal(rejected.status, 400, rejected.text);
    const api = await request('/api/baosys-manager/v1/users/me');
    assert.equal(api.status, 401);
    const direct = await request('/baosys-manager/v1/users/me', { headers: { Accept: 'text/html' } });
    assert.match(direct.headers['content-type'], /text\/html/);
    const legacy = await request('/.well-known/openid-configuration');
    assert.equal(legacy.status, 404);
});

test('a real duplicate account preserves code, HTTP status and traceId through the frontend request layer', { timeout: 60_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    try {
        const page = await context.newPage();
        await page.goto(`${issuer}/#/users-management`, { waitUntil: 'domcontentloaded', timeout: 30_000 });
        await login(page);
        await expect(page.locator('input[autocomplete="username"]')).toBeHidden();
        await page.addScriptTag({ content: requestHarnessBundle });
        assert.equal(await page.evaluate(() => Boolean(window.requestHarness)), true);
        const response = page.waitForResponse(res =>
            res.url() === `${origin}/api/baosys-manager/v1/users` && res.request().method() === 'POST',
            { timeout: 30_000 });
        const error = await page.evaluate(async () => {
            const { api, createUser } = window.requestHarness;
            try {
                await createUser({ name: 'admin', pass: 'Duplicate123!test',
                    enabled: true, permissions: ['MGR'], defaultSystemType: 'MGR' });
                return null;
            } catch (failure) {
                return { normalized: failure instanceof api.RequestError, message: failure.message,
                    status: failure.status, code: failure.code, traceId: failure.traceId };
            }
        });
        const wire = await response;
        const body = await wire.json();
        assert.equal(wire.status(), 409);
        assert.equal(body.code, 'USER_409_001');
        assert.equal(typeof body.traceId, 'string');
        assert.ok(body.traceId.length > 0);
        assert.deepEqual(error, { normalized: true, message: '账户名称已存在',
            status: 409, code: body.code, traceId: body.traceId });
    } finally { await context.close(); }
});
