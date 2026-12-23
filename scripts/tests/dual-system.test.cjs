const assert = require('node:assert/strict');
const { spawn, spawnSync } = require('node:child_process');
const { generateKeyPairSync, randomUUID } = require('node:crypto');
const fs = require('node:fs');
const http = require('node:http');
const https = require('node:https');
const net = require('node:net');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { before, after, test } = require('node:test');
const { chromium, expect } = require('../../baosys-manager-ui/node_modules/@playwright/test');

// Real dual-subsystem E2E verification:
// Browser -> Nginx (TLS) -> Manager Web + Notes Web (both CSRF enabled) -> Manager Service + Notes Service -> PostgreSQL 17.
// Run after `mvn -Pexamples verify -DskipTests`.
const root = path.resolve(__dirname, '../..');
const artifacts = path.join(root, '.run', 'dual-system-tests');
fs.mkdirSync(artifacts, { recursive: true });
const directory = fs.mkdtempSync(path.join(artifacts, 'run-'));
const runId = `baosys-dual-${randomUUID().slice(0, 8)}`;
const containers = [];
const processes = [];
const adminPassword = 'DualAdmin123!test';
const userPassword = 'DemoUser123!test';

let browser, probe, origin, issuer, publicPort, dbContainer;
let writerAccountId, readerAccountId, otherAccountId;

function command(executable, args) {
    const result = spawnSync(executable, args, {
        cwd: root, encoding: 'utf8', windowsHide: true, timeout: 60_000,
    });
    assert.ifError(result.error);
    assert.equal(result.status, 0, result.stdout + result.stderr);
    return result.stdout.trim();
}

function startJava(name, jar, env) {
    const jarPath = path.join(root, jar);
    assert.ok(fs.existsSync(jarPath), `Build ${jar} first (mvn -Pexamples verify -DskipTests)`);
    const environment = { ...process.env, ...env };
    delete environment.SERVER_FORWARD_HEADERS_STRATEGY;
    const logFile = path.join(directory, `${name}.log`);
    const log = fs.openSync(logFile, 'w');
    const child = spawn('java', ['-jar', jarPath], {
        cwd: directory, env: environment, windowsHide: true,
        stdio: ['ignore', log, log],
    });
    fs.closeSync(log);
    child.serviceName = name;
    child.logFile = logFile;
    processes.push(child);
    child.on('error', error => { child.launchError = error; });
}

function tailLog(logFile, maxLines = 40) {
    try {
        return fs.readFileSync(logFile, 'utf8').trim().split(/\r?\n/).slice(-maxLines).join('\n');
    } catch {
        return '(unable to read log)';
    }
}

async function until(check, description) {
    const deadline = Date.now() + 120_000;
    while (Date.now() < deadline) {
        for (const child of processes) {
            assert.ifError(child.launchError);
            assert.equal(
                child.exitCode,
                null,
                `${description}: ${child.serviceName || 'Java'} exited (${child.exitCode}); logs in ${directory}\n${tailLog(child.logFile)}`,
            );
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

function cookiePair(setCookies, name) {
    const entry = (setCookies || []).find(item => item.startsWith(`${name}=`));
    assert.ok(entry, `Missing cookie ${name} in ${JSON.stringify(setCookies)}`);
    return entry.split(';')[0];
}

async function loginApi(username, password) {
    const csrfRes = await request('/api/baosys-manager/v1/browser-auth/csrf');
    const csrfBody = json(csrfRes);
    const csrfCookie = cookiePair(csrfRes.headers['set-cookie'], 'BAOSYS-XSRF-TOKEN');
    const res = await request('/api/baosys-manager/v1/browser-auth/login', {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
            Cookie: csrfCookie,
            [csrfBody.headerName]: csrfBody.token,
        },
        body: JSON.stringify({ username, password }),
    });
    json(res, 200);
    return {
        accessCookie: cookiePair(res.headers['set-cookie'], 'BAOSYS_ACCESS_TOKEN'),
        csrfCookie,
        csrfHeader: csrfBody.headerName,
        csrfToken: csrfBody.token,
    };
}

async function seedDemoUser(adminSession, name, permissions) {
    const res = await request('/api/baosys-manager/v1/users', {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
            Cookie: `${adminSession.accessCookie}; ${adminSession.csrfCookie}`,
            [adminSession.csrfHeader]: adminSession.csrfToken,
        },
        body: JSON.stringify({
            name,
            pass: userPassword,
            permissions,
            enabled: true,
            defaultSystemType: 'DEMO',
        }),
    });
    return json(res, 200).data.id;
}

async function submitLoginForm(page, username, password) {
    await page.locator('input[autocomplete="username"]').fill(username);
    await page.locator('input[autocomplete="current-password"]').fill(password);
    await page.locator('button[type="submit"]').click();
}

before(async () => {
    console.log(`Dual-system E2E artifacts: ${directory}`);
    const [managerServicePort, managerWebPort, notesServicePort, notesWebPort, tlsPort] = await freePorts(5);
    publicPort = tlsPort;
    origin = `https://app.baosys.test:${publicPort}`;
    issuer = `${origin}/baosys-manager`;

    const key = generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ format: 'jwk' });
    fs.writeFileSync(path.join(directory, 'jwks.json'), JSON.stringify({
        keys: [{ ...key, kid: runId, alg: 'RS256', use: 'sig' }],
    }));
    command('keytool', ['-genkeypair', '-alias', 'test', '-keyalg', 'RSA', '-keysize', '2048',
        '-storetype', 'PKCS12', '-keystore', path.join(directory, 'tls.p12'),
        '-storepass', 'proxy-test', '-dname', 'CN=app.baosys.test', '-validity', '2',
        '-ext', 'SAN=dns:app.baosys.test']);
    command('java', [path.join(__dirname, 'ExportTestCertificate.java'), directory]);

    probe = http.createServer((req, res) => {
        res.setHeader('Content-Type', 'application/json');
        res.end(JSON.stringify({ peer: req.socket.remoteAddress }));
    });
    await new Promise(resolve => probe.listen(0, '0.0.0.0', resolve));

    const baseRoutes = fs.readFileSync(path.join(root, 'docs/nginx-path-routing.conf'), 'utf8')
        .replaceAll('127.0.0.1:9090', `host.docker.internal:${managerServicePort}`)
        .replaceAll('127.0.0.1:8080', `host.docker.internal:${managerWebPort}`);
    const routes = `${baseRoutes.trimEnd()}

# DEMO Notes subsystem routes appended dynamically for dual-system E2E
location ^~ /api/baosys-notes/ {
    proxy_pass http://host.docker.internal:${notesWebPort};
}
location = /baosys-notes {
    return 308 /baosys-notes/$is_args$args;
}
location ^~ /baosys-notes/ {
    proxy_pass http://host.docker.internal:${notesWebPort}/;
}
`;
    fs.writeFileSync(path.join(directory, 'routes.conf'), routes);
    fs.writeFileSync(path.join(directory, 'nginx.conf'), `
events {}
http {
    include /etc/nginx/mime.types;
    access_log off;
    server {
        listen ${publicPort} ssl;
        server_name app.baosys.test;
        ssl_certificate /test/cert.pem;
        ssl_certificate_key /test/key.pem;
        include /test/routes.conf;
        location = /__proxy_probe { proxy_pass http://host.docker.internal:${probe.address().port}; }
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
    const trustedProxies = proxyPeer.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

    dbContainer = `${runId}-postgres`;
    containers.push(dbContainer);
    command('docker', ['run', '-d', '--name', dbContainer,
        '-p', '127.0.0.1::5432', '-e', 'POSTGRES_DB=baosys',
        '-e', 'POSTGRES_USER=baosys', '-e', 'POSTGRES_PASSWORD=dual-test', 'postgres:17-alpine']);
    const dbPort = command('docker', ['port', dbContainer, '5432/tcp']).split(':').at(-1);
    await until(async () => {
        const result = spawnSync('docker', ['exec', dbContainer, 'pg_isready', '-U', 'baosys'],
            { encoding: 'utf8', windowsHide: true, timeout: 5000 });
        return result.status === 0;
    }, 'PostgreSQL');

    const dbEnv = {
        DB_URL: `jdbc:postgresql://127.0.0.1:${dbPort}/baosys`,
        DB_USERNAME: 'baosys',
        DB_PASSWORD: 'dual-test',
    };
    const common = {
        JWT_ISSUER: issuer,
        JWT_JWK_SET_URI: `http://127.0.0.1:${managerServicePort}/baosys-manager/oauth2/jwks`,
        MANAGER_PUBLIC_ORIGIN: origin,
        BASE_URL: origin,
        CSRF_ENABLED: 'true',
        LOG_PATH: path.join(directory, 'logs'),
    };

    const dualSystemsPath = path.join(directory, 'baosys-systems-dual.yml');
    const baseSystems = fs.readFileSync(path.join(root, 'baosys-systems.yml'), 'utf8').trimEnd();
    fs.writeFileSync(dualSystemsPath, `${baseSystems}
    - system-type: DEMO
      ui-base-url: "\${NOTES_UI_BASE_URL:\${BASE_URL:http://localhost:8081}/baosys-notes/}"
      home-path: /
      name: { zh-CN: 便笺示例, en-US: Notes Demo }
      permissions:
        - code: DEMO:note:list
          name: { zh-CN: 查看便笺, en-US: View notes }
        - code: DEMO:note:create
          name: { zh-CN: 新建便笺, en-US: Create notes }
`);

    startJava('manager-service', 'baosys-manager/baosys-manager-service/target/baosys-manager.jar', {
        ...common, ...dbEnv,
        MANAGER_FORWARD_HEADERS_STRATEGY: 'framework',
        MANAGER_PORT: String(managerServicePort),
        JWT_JWK_SET_LOCATION: pathToFileURL(path.join(directory, 'jwks.json')).href,
        BAOSYS_SYSTEMS_CONFIG: pathToFileURL(dualSystemsPath).href,
        DEFAULT_ADMIN_ENABLED: 'true',
        DEFAULT_ADMIN_USERNAME: 'admin',
        DEFAULT_ADMIN_PASSWORD: adminPassword,
    });
    startJava('manager-web', 'baosys-manager-web/target/baosys-manager-web.jar', {
        ...common,
        GATEWAY_PORT: String(managerWebPort),
        MANAGER_SERVICE_URL: `http://127.0.0.1:${managerServicePort}`,
        GATEWAY_TRUSTED_PROXIES: trustedProxies,
    });
    startJava('notes-service', 'examples/notes/baosys-notes/baosys-notes-service/target/baosys-notes.jar', {
        ...common, ...dbEnv,
        NOTES_FORWARD_HEADERS_STRATEGY: 'framework',
        NOTES_PORT: String(notesServicePort),
    });
    startJava('notes-web', 'examples/notes/baosys-notes-web/target/baosys-notes-web.jar', {
        ...common,
        NOTES_GATEWAY_PORT: String(notesWebPort),
        NOTES_SERVICE_URL: `http://127.0.0.1:${notesServicePort}`,
        GATEWAY_TRUSTED_PROXIES: trustedProxies,
    });

    await until(async () => (await request(`${issuer}/.well-known/openid-configuration`)).status === 200, 'Manager Service');
    await until(async () => (await request('/baosys-manager/')).status === 200, 'Manager Web');
    await until(async () => (await request('/api/baosys-manager/v1/browser-auth/csrf')).status === 200, 'Manager CSRF');
    await until(async () => (await request(`http://127.0.0.1:${notesServicePort}/baosys-notes/actuator/health/readiness`)).status === 200, 'Notes Service');
    await until(async () => (await request(`http://127.0.0.1:${notesWebPort}/actuator/health/readiness`)).status === 200, 'Notes Web');
    await until(async () => (await request('/baosys-notes/')).status === 200, 'Notes SPA');

    const admin = await loginApi('admin', adminPassword);
    writerAccountId = await seedDemoUser(admin, 'demo-writer', ['DEMO', 'DEMO:note:list', 'DEMO:note:create']);
    readerAccountId = await seedDemoUser(admin, 'demo-reader', ['DEMO', 'DEMO:note:list']);
    otherAccountId = await seedDemoUser(admin, 'demo-other', ['DEMO', 'DEMO:note:list', 'DEMO:note:create']);

    browser = await chromium.launch({
        channel: process.env.PLAYWRIGHT_CHANNEL || (process.env.CI ? 'chromium' : 'msedge'),
        headless: true,
        args: ['--no-proxy-server', '--host-resolver-rules=MAP app.baosys.test 127.0.0.1'],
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
    await new Promise(resolve => (probe ? probe.close(resolve) : resolve()));
    for (const container of containers.reverse()) {
        command('docker', ['rm', '-f', '-v', container]);
    }
});

test('unauthenticated DEMO visit redirects to Manager login, returns to DEMO, creates note with stable account_id, and preserves error code + traceId', { timeout: 45_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    try {
        const page = await context.newPage();
        await page.addInitScript(() => localStorage.setItem('baosys-locale', 'zh-CN'));
        await page.goto(`${origin}/baosys-notes/#/notes`);
        await expect(page).toHaveURL(/\/baosys-manager\/#\/login\?redirect_url=/);

        await submitLoginForm(page, 'demo-writer', userPassword);
        await expect(page).toHaveURL(/\/baosys-notes\/#\/notes/);
        await expect(page.getByText('暂无便笺')).toBeVisible();

        // Create a note through Notes Web gateway (CSRF enabled).
        await page.getByPlaceholder('请输入便笺标题').fill('Sprint Note');
        await page.getByPlaceholder('请输入便笺内容（可选）').fill('Persisted in notes schema');
        await page.getByTestId('note-create-submit').click();

        await expect(page.getByTestId('note-item')).toHaveCount(1);
        await expect(page.getByTestId('note-item')).toContainText('Sprint Note');
        await expect(page.getByTestId('note-item')).toContainText(`归属账户 ID: ${writerAccountId}`);

        // Verify independent PostgreSQL notes.demo_note stores stable account_id.
        const ownerInDb = command('docker', [
            'exec', dbContainer, 'psql', '-U', 'baosys', '-d', 'baosys', '-tAc',
            "SELECT owner_account_id FROM notes.demo_note WHERE title='Sprint Note'",
        ]);
        assert.equal(ownerInDb, String(writerAccountId));

        // Duplicate title preserves business error code NOTE_409_001 and non-empty traceId in UI.
        await page.getByPlaceholder('请输入便笺标题').fill('Sprint Note');
        await page.getByTestId('note-create-submit').click();
        await expect(page.getByTestId('note-submit-error')).toBeVisible();
        await expect(page.getByTestId('note-error-code')).toHaveText('NOTE_409_001');
        const traceId = (await page.getByTestId('note-error-trace-id').textContent()).trim();
        assert.ok(traceId.length > 0, 'Expected non-empty traceId in UI error banner');

        // Verify the shared CSRF cookie issued by Manager protects writes across both gateways.
        const cookies = await context.cookies(origin);
        assert.ok(cookies.some(c => c.name === 'BAOSYS-XSRF-TOKEN'), 'Missing shared CSRF cookie');
    } finally {
        await context.close();
    }
});

test('re-logging in with a new login session still recognizes existing notes by stable account_id', { timeout: 30_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    try {
        const page = await context.newPage();
        await page.addInitScript(() => localStorage.setItem('baosys-locale', 'zh-CN'));
        await page.goto(`${origin}/baosys-notes/#/notes`);
        await expect(page).toHaveURL(/\/baosys-manager\/#\/login\?redirect_url=/);
        await submitLoginForm(page, 'demo-writer', userPassword);
        await expect(page).toHaveURL(/\/baosys-notes\/#\/notes/);
        await expect(page.getByTestId('note-item')).toContainText('Sprint Note');
    } finally {
        await context.close();
    }
});

test('missing DEMO:note:create hides UI creation and returns 403 at Notes API; missing MGR returns 403 at Manager API', { timeout: 30_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    try {
        const page = await context.newPage();
        await page.addInitScript(() => localStorage.setItem('baosys-locale', 'zh-CN'));
        await page.goto(`${origin}/baosys-notes/#/notes`);
        await expect(page).toHaveURL(/\/baosys-manager\/#\/login\?redirect_url=/);
        await submitLoginForm(page, 'demo-reader', userPassword);
        await expect(page).toHaveURL(/\/baosys-notes\/#\/notes/);
        await expect(page.getByText('暂无便笺')).toBeVisible();
        await expect(page.getByTestId('note-create-submit')).toHaveCount(0);

        const statuses = await page.evaluate(async () => {
            const csrf = await (await fetch('/api/baosys-manager/v1/browser-auth/csrf', { credentials: 'include' })).json();
            const postNote = await fetch('/api/baosys-notes/v1/notes', {
                method: 'POST',
                credentials: 'include',
                headers: { 'Content-Type': 'application/json', [csrf.headerName]: csrf.token },
                body: JSON.stringify({ title: 'Forbidden', content: '' }),
            });
            const mgrUsers = await fetch('/api/baosys-manager/v1/users', { credentials: 'include' });
            return { postNote: postNote.status, mgrUsers: mgrUsers.status };
        });
        assert.deepEqual(statuses, { postNote: 403, mgrUsers: 403 });
    } finally {
        await context.close();
    }
});

test('same-origin multi-tab concurrent refresh uses Manager CSRF once, account switch isolates data, and sign-out clears session', { timeout: 45_000 }, async () => {
    const context = await browser.newContext({ ignoreHTTPSErrors: true });
    try {
        const tabA = await context.newPage();
        const tabB = await context.newPage();
        await context.addInitScript(() => localStorage.setItem('baosys-locale', 'zh-CN'));

        await tabA.goto(`${origin}/baosys-notes/#/notes`);
        await expect(tabA).toHaveURL(/\/baosys-manager\/#\/login\?redirect_url=/);
        await submitLoginForm(tabA, 'demo-writer', userPassword);
        await expect(tabA).toHaveURL(/\/baosys-notes\/#\/notes/);
        await expect(tabA.getByTestId('note-item')).toContainText('Sprint Note');

        await tabB.goto(`${origin}/baosys-notes/#/notes`);
        await expect(tabB.getByTestId('note-item')).toContainText('Sprint Note');

        // Corrupt access token cookie while preserving refresh cookie, then trigger concurrent refreshes in both tabs.
        let refreshCalls = 0;
        let managerCsrfCalls = 0;
        context.on('request', req => {
            const p = new URL(req.url()).pathname;
            if (p === '/api/baosys-manager/v1/browser-auth/refresh' && req.method() === 'POST') refreshCalls++;
            if (p === '/api/baosys-manager/v1/browser-auth/csrf' && req.method() === 'GET') managerCsrfCalls++;
        });
        await context.addCookies([{
            name: 'BAOSYS_ACCESS_TOKEN',
            value: 'expired.invalid.jwt',
            url: origin,
            httpOnly: true,
            sameSite: 'Lax',
        }]);

        await Promise.all([
            tabA.getByRole('button', { name: '刷新' }).click(),
            tabB.getByRole('button', { name: '刷新' }).click(),
        ]);
        await expect(tabA.getByTestId('note-item')).toContainText('Sprint Note');
        await expect(tabB.getByTestId('note-item')).toContainText('Sprint Note');
        assert.equal(refreshCalls, 1, `Expected single coordinated refresh across tabs, got ${refreshCalls}`);
        assert.ok(managerCsrfCalls >= 1, 'Expected refresh to obtain CSRF token from Manager gateway');

        // Switch account in Tab A to demo-other -> Tab B updates and does not show demo-writer's notes.
        await tabA.goto(`${origin}/baosys-manager/#/login?redirect_url=${encodeURIComponent(`${origin}/baosys-notes/#/notes`)}`);
        await submitLoginForm(tabA, 'demo-other', userPassword);
        await expect(tabA).toHaveURL(/\/baosys-notes\/#\/notes/);
        await expect(tabA.getByText('暂无便笺')).toBeVisible();
        await tabB.bringToFront();
        await expect(tabB.getByText('暂无便笺')).toBeVisible();
        assert.notEqual(otherAccountId, writerAccountId);

        // Sign out from Tab B via shared Header -> Manager sign-out -> Manager login; APIs return 401.
        await tabB.getByRole('button', { name: '退出登录' }).click();
        await expect(tabB).toHaveURL(/\/baosys-manager\/#\/login/);
        const afterSignOut = await tabB.evaluate(async () => ({
            me: (await fetch('/api/baosys-manager/v1/users/me', { credentials: 'include' })).status,
            notes: (await fetch('/api/baosys-notes/v1/notes', { credentials: 'include' })).status,
        }));
        assert.deepEqual(afterSignOut, { me: 401, notes: 401 });
    } finally {
        await context.close();
    }
});
