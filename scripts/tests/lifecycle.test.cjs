const assert = require('node:assert/strict');
const { spawn, spawnSync } = require('node:child_process');
const { generateKeyPairSync, createPrivateKey, createPublicKey, sign, verify } = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { test, before, after } = require('node:test');

const root = path.resolve(__dirname, '../..');
const windows = process.platform === 'win32';
const temporaryRoot = path.join(root, '.run', 'lifecycle-tests');
fs.mkdirSync(temporaryRoot, { recursive: true });
const suite = fs.mkdtempSync(path.join(temporaryRoot, 'run with spaces '));
const env = { ...process.env };
for (const key of Object.keys(env)) {
    if (/^(JWT_|DEFAULT_ADMIN_|LOGGING_|LOG_PATH$|PROBE_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)/i.test(key)) {
        delete env[key];
    }
}
const key = JSON.stringify({ keys: [{
    ...generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey.export({ format: 'jwk' }),
    kid: 'lifecycle-test', use: 'sig', alg: 'RS256',
}] });

function command(executable, args, options = {}) {
    const result = spawnSync(executable, args, {
        cwd: suite, env, encoding: 'utf8', timeout: 60_000, windowsHide: true, ...options,
    });
    assert.ifError(result.error);
    return result;
}

function success(result) {
    assert.equal(result.status, 0, result.stdout + result.stderr);
}

function copy(relative, directory) {
    const target = path.join(directory, relative);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.copyFileSync(path.join(root, relative), target);
}

function fixture() {
    const directory = fs.mkdtempSync(path.join(suite, 'application '));
    for (const file of ['startup.bat', 'startup.sh', 'scripts/startup.ps1', 'scripts/GenerateSigningKey.java']) {
        copy(file, directory);
    }
    fs.mkdirSync(path.join(directory, 'out'));
    for (const jar of ['baosys-manager.jar', 'baosys-manager-web.jar', 'stale.jar', 'custom app.jar']) {
        fs.copyFileSync(path.join(suite, 'probe.jar'), path.join(directory, 'out', jar));
    }
    return directory;
}

function report(directory, jar = 'baosys-manager.jar') {
    return JSON.parse(fs.readFileSync(path.join(directory, '.run', jar + '.json'), 'utf8'));
}

function alive(pid) {
    try { process.kill(pid, 0); return true; } catch (error) {
        if (error.code === 'ESRCH') return false;
        throw error;
    }
}

before(() => {
    success(command('javac', ['-d', suite, path.join(__dirname, 'StartupProbe.java')]));
    success(command('jar', ['--create', '--file', path.join(suite, 'probe.jar'),
        '--main-class', 'StartupProbe', '-C', suite, 'StartupProbe.class']));
});

after(() => {
    const resolved = fs.realpathSync(suite);
    assert.equal(path.dirname(resolved), fs.realpathSync(temporaryRoot));
    fs.rmSync(resolved, { recursive: true });
});

const launchers = windows ? ['windows'] : ['bash'];
if (windows && process.env.BAOSYS_TEST_BASH) launchers.push('bash');

function launch(launcher, directory, args = [], overrides = {}) {
    const options = { env: { ...env, ...overrides } };
    if (launcher === 'bash') {
        return command(process.env.BAOSYS_TEST_BASH || 'bash', [path.join(directory, 'startup.sh'), ...args], options);
    }
    const line = `""${path.join(directory, 'startup.bat')}" ${args.map(arg => `"${arg}"`).join(' ')}"`;
    return command('cmd.exe', ['/d', '/s', '/c', line], { ...options, windowsVerbatimArguments: true });
}

for (const launcher of launchers) {
    const start = (...args) => launch(launcher, ...args);

    test(`${launcher}: migrates the same key, starts selected jars and stops only its own group`, async () => {
        const directory = fixture();
        const legacy = path.join(directory, 'out/signing-jwks.json');
        fs.writeFileSync(legacy, key);
        const unrelated = spawn('java', ['-jar', path.join(suite, 'probe.jar')], {
            cwd: directory, env: { ...env, PROBE_HOLD: 'true' }, stdio: 'ignore', windowsHide: true,
        });
        try {
            const selected = ['baosys-manager.jar', 'baosys-manager-web.jar'];
            const result = start(directory, selected, { PROBE_PEER: 'baosys-manager-web.jar' });
            assert.equal(result.status, 23, result.stdout + result.stderr);
            const first = report(directory);
            assert.equal(first.cwd, path.join(directory, '.run'));
            assert.equal(first.JWT_JWK_SET_LOCATION, 'file:./signing-jwks.json');
            assert.equal(first.DEFAULT_ADMIN_ENABLED, 'true');
            assert.equal(first.DEFAULT_ADMIN_USERNAME, 'admin');
            assert.equal(first.DEFAULT_ADMIN_PASSWORD, 'LocalAdmin123!');
            assert.equal(first.LOGGING_FILE_NAME, null);
            assert.equal(fs.readFileSync(legacy, 'utf8'), key);
            assert.equal(fs.readFileSync(path.join(directory, '.run/signing-jwks.json'), 'utf8'), key);
            assert.equal(fs.existsSync(path.join(directory, '.run/stale.jar.json')), false);
            assert.equal(fs.existsSync(path.join(directory, '.run/custom app.jar.json')), false);
            assert.equal(alive(report(directory, 'baosys-manager-web.jar').pid), false);
            assert.equal(alive(unrelated.pid), true);
            fs.unlinkSync(path.join(directory, '.run/baosys-manager-web.jar.json'));
            const completed = start(directory, selected, { PROBE_PEER: 'baosys-manager-web.jar', PROBE_EXIT: '0' });
            success(completed);
            assert.equal(alive(report(directory, 'baosys-manager-web.jar').pid), false);
            const restart = start(directory, ['custom app.jar']);
            assert.equal(restart.status, 23, restart.stdout + restart.stderr);
            assert.equal(fs.readFileSync(path.join(directory, '.run/signing-jwks.json'), 'utf8'), key);
        } finally {
            unrelated.kill();
            await new Promise(resolve => unrelated.once('close', resolve));
        }
    });

    test(`${launcher}: auto-discovers runnable jars in priority order and ignores sources/javadoc jars`, () => {
        const directory = fixture();
        for (const extra of ['baosys-ai.jar', 'baosys-ai-web.jar', 'baosys-manager-sources.jar', 'baosys-manager-javadoc.jar']) {
            fs.copyFileSync(path.join(suite, 'probe.jar'), path.join(directory, 'out', extra));
        }
        const result = start(directory, [], { PROBE_PEER: 'baosys-ai-web.jar' });
        assert.equal(result.status, 23, result.stdout + result.stderr);
        const started = result.stdout
            .split(/\r?\n/)
            .map(line => line.trim())
            .filter(line => line.startsWith('Starting '))
            .map(line => line.slice('Starting '.length));
        assert.deepEqual(started, [
            'baosys-manager.jar',
            'baosys-ai.jar',
            'custom app.jar',
            'stale.jar',
            'baosys-manager-web.jar',
            'baosys-ai-web.jar',
        ]);
        assert.equal(fs.existsSync(path.join(directory, '.run/baosys-manager-sources.jar.json')), false);
        assert.equal(fs.existsSync(path.join(directory, '.run/baosys-manager-javadoc.jar.json')), false);
        assert.equal(alive(report(directory, 'baosys-ai-web.jar').pid), false);
        if (fs.existsSync(path.join(directory, '.run/baosys-manager-web.jar.json'))) {
            assert.equal(alive(report(directory, 'baosys-manager-web.jar').pid), false);
        }
    });

    test(`${launcher}: refuses conflicting and empty keys without starting applications`, () => {
        const directory = fixture();
        fs.mkdirSync(path.join(directory, '.run'));
        fs.writeFileSync(path.join(directory, 'out/signing-jwks.json'), key);
        const destination = path.join(directory, '.run/signing-jwks.json');
        fs.writeFileSync(destination, 'different key');
        const conflict = start(directory);
        assert.equal(conflict.status, 1, conflict.stdout + conflict.stderr);
        assert.match(conflict.stderr, /Signing keys in out and .run differ/);
        assert.equal(fs.readFileSync(destination, 'utf8'), 'different key');
        assert.equal(fs.readFileSync(path.join(directory, 'out/signing-jwks.json'), 'utf8'), key);
        fs.unlinkSync(path.join(directory, 'out/signing-jwks.json'));
        fs.writeFileSync(destination, '');
        const empty = start(directory);
        assert.equal(empty.status, 1, empty.stdout + empty.stderr);
        assert.match(empty.stderr, /missing or empty/);
        assert.equal(fs.statSync(destination).size, 0);
        assert.equal(fs.existsSync(path.join(directory, '.run/baosys-manager.jar.json')), false);
    });

    test(`${launcher}: preserves external configuration and selects jars with spaces`, () => {
        const directory = fixture();
        const settings = {
            JWT_JWK_SET_LOCATION: 'file:/external keys/signing.json',
            DEFAULT_ADMIN_ENABLED: 'false', DEFAULT_ADMIN_USERNAME: 'custom-admin',
            DEFAULT_ADMIN_PASSWORD: 'custom test password',
            LOGGING_FILE_NAME: path.join(directory, 'external logs/custom app.log'),
            LOGGING_FILE_PATH: path.join(directory, 'external logs'),
            LOG_PATH: path.join(directory, 'fallback logs'), PROBE_EXIT: '0',
        };
        const result = start(directory, ['custom app.jar'], settings);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        const actual = report(directory, 'custom app.jar');
        for (const [name, value] of Object.entries(settings)) {
            if (!name.startsWith('PROBE_')) assert.equal(actual[name], value, name);
        }
        assert.equal(fs.existsSync(path.join(directory, '.run/signing-jwks.json')), false);
        assert.equal(fs.existsSync(path.join(directory, '.run/baosys-manager.jar.json')), false);
        fs.writeFileSync(path.join(directory, 'out/signing-jwks.json'), 'legacy key');
        fs.writeFileSync(path.join(directory, '.run/signing-jwks.json'), 'local key');
        success(start(directory, ['custom app.jar'], settings));
        assert.equal(fs.readFileSync(path.join(directory, 'out/signing-jwks.json'), 'utf8'), 'legacy key');
        assert.equal(fs.readFileSync(path.join(directory, '.run/signing-jwks.json'), 'utf8'), 'local key');
    });

    test(`${launcher}: validates the whole application group before creating runtime files`, () => {
        const directory = fixture();
        fs.unlinkSync(path.join(directory, 'out/baosys-manager-web.jar'));
        const missing = start(directory, ['baosys-manager.jar', 'baosys-manager-web.jar']);
        assert.equal(missing.status, 1, missing.stdout + missing.stderr);
        assert.match(missing.stderr, /Run mvn verify first/);
        assert.equal(fs.existsSync(path.join(directory, '.run')), false);

        for (const entry of fs.readdirSync(path.join(directory, 'out'))) {
            fs.unlinkSync(path.join(directory, 'out', entry));
        }
        fs.copyFileSync(path.join(suite, 'probe.jar'), path.join(directory, 'out/baosys-manager-sources.jar'));
        fs.copyFileSync(path.join(suite, 'probe.jar'), path.join(directory, 'out/baosys-manager-javadoc.jar'));
        const noRunnable = start(directory);
        assert.equal(noRunnable.status, 1, noRunnable.stdout + noRunnable.stderr);
        assert.match(noRunnable.stderr, /No runnable JAR files found in out\. Run mvn verify first\./);
        assert.equal(fs.existsSync(path.join(directory, '.run')), false);

        fs.rmSync(path.join(directory, 'out'), { recursive: true });
        const missingOut = start(directory);
        assert.equal(missingOut.status, 1, missingOut.stdout + missingOut.stderr);
        assert.match(missingOut.stderr, /Directory out does not exist\. Run mvn verify first\./);
        assert.equal(fs.existsSync(path.join(directory, '.run')), false);
    });

    test(`${launcher}: generates a usable key once and reuses it after restart`, () => {
        const directory = fixture();
        const first = start(directory, ['custom app.jar']);
        assert.equal(first.status, 23, first.stdout + first.stderr);
        const keyPath = path.join(directory, '.run/signing-jwks.json');
        const generated = fs.readFileSync(keyPath, 'utf8');
        const privateKey = createPrivateKey({ key: JSON.parse(generated).keys[0], format: 'jwk' });
        const message = Buffer.from('persisted signing key');
        assert.ok(verify('sha256', message, createPublicKey(privateKey), sign('sha256', message, privateKey)));
        const second = start(directory, ['custom app.jar']);
        assert.equal(second.status, 23, second.stdout + second.stderr);
        assert.equal(fs.readFileSync(keyPath, 'utf8'), generated);
    });
}

test('Maven: test/package/clean preserve runtime data; an arbitrary application opts into collection', () => {
    const directory = fixture();
    const pom = fs.readFileSync(path.join(root, 'pom.xml'), 'utf8').replace(/<modules>[\s\S]*?<\/modules>/,
        '<modules><module>new-app</module><module>plain-library</module></modules>');
    fs.writeFileSync(path.join(directory, 'pom.xml'), pom);
    for (const name of ['new-app', 'plain-library']) {
        fs.mkdirSync(path.join(directory, name));
        fs.writeFileSync(path.join(directory, name, 'pom.xml'), `<project>
  <modelVersion>4.0.0</modelVersion>
  <parent><groupId>baosys</groupId><artifactId>baosys</artifactId><version>1.0.0</version></parent>
  <artifactId>${name}</artifactId>
  ${name === 'new-app' ? `<build><plugins>
    <plugin><artifactId>maven-antrun-plugin</artifactId></plugin>
    <plugin><artifactId>maven-jar-plugin</artifactId><configuration><archive><manifest>
      <mainClass>StartupProbe</mainClass>
    </manifest></archive></configuration></plugin>
  </plugins></build>` : ''}
</project>`);
    }
    const source = path.join(directory, 'new-app/src/main/java');
    fs.mkdirSync(source, { recursive: true });
    fs.copyFileSync(path.join(__dirname, 'StartupProbe.java'), path.join(source, 'StartupProbe.java'));
    fs.mkdirSync(path.join(directory, '.run'));
    const preserved = ['out/signing-jwks.json', 'out/previous.log', '.run/signing-jwks.json', '.run/current.log'];
    for (const file of preserved) fs.writeFileSync(path.join(directory, file), file.endsWith('.json') ? key : 'keep log');
    const snapshots = preserved.map(file => fs.readFileSync(path.join(directory, file)));
    function maven(phase) {
        assert.equal(path.dirname(fs.realpathSync(directory)), fs.realpathSync(suite));
        const args = ['-B', '-o', '-ntp', '-Dcheckstyle.skip=true', phase];
        const result = windows
            ? command('cmd.exe', ['/d', '/s', '/c', 'mvn.cmd', ...args], { cwd: directory })
            : command('mvn', args, { cwd: directory });
        success(result);
        preserved.forEach((file, i) => assert.deepEqual(fs.readFileSync(path.join(directory, file)), snapshots[i], file));
        assert.ok(fs.existsSync(path.join(directory, 'out/stale.jar')));
    }
    for (const phase of ['test', 'package', 'verify']) maven(phase);
    const output = path.join(directory, 'out/new-app-1.0.0.jar');
    assert.deepEqual(fs.readFileSync(output), fs.readFileSync(path.join(directory, 'new-app/target/new-app-1.0.0.jar')));
    assert.equal(fs.existsSync(path.join(directory, 'out/plain-library-1.0.0.jar')), false);
    success(launch(launchers[0], directory, ['new-app-1.0.0.jar'], { PROBE_EXIT: '0' }));
    maven('clean');
    assert.equal(fs.existsSync(output), false);
    maven('verify');
    assert.ok(fs.existsSync(output));
    success(launch(launchers[0], directory, ['new-app-1.0.0.jar'], { PROBE_EXIT: '0' }));
    assert.equal(report(directory, 'new-app-1.0.0.jar').JWT_JWK_SET_LOCATION, 'file:./signing-jwks.json');
    assert.equal(fs.readFileSync(path.join(directory, '.run/signing-jwks.json'), 'utf8'), key);
});
