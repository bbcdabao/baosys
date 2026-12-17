'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { parseArgs, generateSubsystem } = require('../init-subsystem.cjs');

test('rejects invalid or reserved codes and slugs', () => {
    assert.throws(() => parseArgs(['--code', 'crm', '--slug', 'crm']), /Invalid --code/);
    assert.throws(() => parseArgs(['--code', 'MGR', '--slug', 'crm']), /conflicts with a built-in/);
    assert.throws(() => parseArgs(['--code', 'CRM', '--slug', 'CRM']), /Invalid --slug/);
    assert.throws(() => parseArgs(['--code', 'CRM', '--slug', 'ai']), /conflicts with a built-in/);
    assert.throws(
        () => parseArgs(['--code', 'CRM', '--slug', 'crm', '--service-port', '9093', '--web-port', '9093']),
        /must be distinct/
    );
});

test('generates clean three-directory subsystem skeleton with hyphenated slug', () => {
    const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'baosys-init-'));
    try {
        const cfg = parseArgs([
            '--code', 'ORDER_HUB',
            '--slug', 'order-hub',
            '--name-zh', '订单中心',
            '--name-en', 'Order Hub',
            '--service-port', '9095',
            '--web-port', '8085',
            '--ui-port', '5178',
            '--out-dir', tmpDir,
        ]);

        const generated = generateSubsystem(cfg);
        assert.ok(generated.length > 35, 'should generate complete api/service/web/ui/docker files');

        const mustExist = [
            'baosys-order-hub/pom.xml',
            'baosys-order-hub/baosys-order-hub-api/pom.xml',
            'baosys-order-hub/baosys-order-hub-service/Dockerfile',
            'baosys-order-hub/baosys-order-hub-service/.dockerignore',
            'baosys-order-hub/baosys-order-hub-service/src/main/java/baosys/orderhub/OrderHubApplication.java',
            'baosys-order-hub/baosys-order-hub-service/src/main/resources/db/migration/V1__init_order_hub.sql',
            'baosys-order-hub-web/Dockerfile',
            'baosys-order-hub-web/src/main/java/baosys/orderhubweb/OrderHubWebApplication.java',
            'baosys-order-hub-ui/package.json',
            'baosys-order-hub-ui/src/layouts/OrderHubLayout.vue',
        ];
        for (const rel of mustExist) {
            assert.ok(fs.existsSync(path.join(tmpDir, rel)), `missing expected file: ${rel}`);
        }

        const servicePom = fs.readFileSync(
            path.join(tmpDir, 'baosys-order-hub/baosys-order-hub-service/pom.xml'),
            'utf8'
        );
        assert.match(servicePom, /<relativePath>\.\.\/\.\.\/pom\.xml<\/relativePath>/);
        assert.match(servicePom, /<finalName>baosys-order-hub<\/finalName>/);

        const serviceYml = fs.readFileSync(
            path.join(tmpDir, 'baosys-order-hub/baosys-order-hub-service/src/main/resources/application.yml'),
            'utf8'
        );
        assert.match(serviceYml, /ORDER_HUB_PORT:9095/);
        assert.match(serviceYml, /ORDER_HUB_DB_SCHEMA:order_hub/);
        assert.match(serviceYml, /table: flyway_schema_history_order_hub/);

        const uiPkg = JSON.parse(
            fs.readFileSync(path.join(tmpDir, 'baosys-order-hub-ui/package.json'), 'utf8')
        );
        assert.equal(uiPkg.name, 'baosys-order-hub-ui');
        assert.equal(uiPkg.dependencies['@baosys/common-ui'], 'file:../baosys-common-ui');

        const layoutVue = fs.readFileSync(
            path.join(tmpDir, 'baosys-order-hub-ui/src/layouts/OrderHubLayout.vue'),
            'utf8'
        );
        assert.match(layoutVue, /system-permission="ORDER_HUB"/);
        assert.doesNotMatch(layoutVue, /\bDEMO\b/);

        // Prevent accidental overwrite on second invocation.
        assert.throws(() => generateSubsystem(cfg), /already exists/);
    } finally {
        fs.rmSync(tmpDir, { recursive: true, force: true });
    }
});
