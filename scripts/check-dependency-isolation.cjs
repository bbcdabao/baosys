#!/usr/bin/env node
'use strict';

// Cross-platform Maven runtime dependency boundary check.
// Usage:
//   node scripts/check-dependency-isolation.cjs [--examples] [--offline]
const { spawnSync } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

const args = new Set(process.argv.slice(2));
const includeExamples = args.has('--examples');
const offline = args.has('--offline');
for (const arg of args) {
    if (arg !== '--examples' && arg !== '--offline') {
        console.error(`Unknown argument: ${arg}`);
        console.error('Usage: node scripts/check-dependency-isolation.cjs [--examples] [--offline]');
        process.exit(2);
    }
}

const repoRoot = path.resolve(__dirname, '..');
const mvnArgs = ['-B'];
if (offline) {
    mvnArgs.push('-o');
}
if (includeExamples) {
    mvnArgs.push('-Pexamples');
}
mvnArgs.push('dependency:tree', '-Dscope=runtime', '-DoutputFile=target/dependency-isolation.txt');

const result = process.platform === 'win32'
    ? spawnSync('cmd.exe', ['/d', '/s', '/c', 'mvn', ...mvnArgs], { cwd: repoRoot, stdio: 'inherit' })
    : spawnSync('mvn', mvnArgs, { cwd: repoRoot, stdio: 'inherit' });

if (result.error) {
    console.error(`Failed to execute Maven: ${result.error.message}`);
    process.exit(1);
}
if (result.status !== 0) {
    console.error('Maven dependency resolution failed.');
    process.exit(result.status ?? 1);
}

const reactive = [
    'spring-webflux',
    'reactor-core',
    'reactive-streams',
    'reactor-netty-http',
    'context-propagation',
    'baosys-common-gateway',
];
const servlet = [
    'spring-webmvc',
    'jakarta.servlet-api',
    'tomcat-embed-core',
    'spring-boot-starter-web',
    'spring-boot-starter-webmvc',
    'baosys-common-resource',
];
const retired = [
    'baosys-common-security-gateway',
    'baosys-common-security-resource',
    'baosys-common-password',
];
const managerModules = [
    'baosys-manager-api',
    'baosys-manager-service',
    'baosys-manager-web',
];

const checks = [
    { module: 'baosys-common-api', banned: [], required: [], empty: true },
    {
        module: 'baosys-common',
        banned: [...reactive, ...servlet, 'spring-web', 'spring-security-core', 'baosys-common-security-core'],
        required: ['baosys-common-api'],
    },
    {
        module: 'baosys-common-gateway',
        banned: servlet,
        required: ['baosys-common', 'baosys-common-security-core', 'spring-webflux', 'context-propagation'],
    },
    {
        module: 'baosys-common-resource',
        banned: reactive,
        required: ['baosys-common', 'baosys-common-security-core', 'spring-webmvc'],
    },
    {
        module: 'baosys-manager-web',
        banned: servlet,
        required: ['baosys-common-gateway', 'spring-webflux'],
    },
    {
        module: 'baosys-manager/baosys-manager-service',
        banned: reactive,
        required: ['baosys-common-resource', 'spring-webmvc'],
    },
    {
        module: 'baosys-ai/baosys-ai-api',
        banned: [...reactive, ...servlet, 'spring-security-core', 'baosys-common-security-core', ...managerModules],
        required: ['baosys-common-api'],
    },
    {
        module: 'baosys-ai/baosys-ai-service',
        banned: [...reactive, ...managerModules],
        required: ['baosys-common-resource', 'spring-webmvc'],
    },
    {
        module: 'baosys-ai-web',
        banned: [...servlet, ...managerModules],
        required: ['baosys-common-gateway', 'spring-webflux'],
    },
];

if (includeExamples) {
    checks.push(
        {
            module: 'examples/notes/baosys-notes/baosys-notes-api',
            banned: [...reactive, ...servlet, 'spring-security-core', 'baosys-common-security-core', ...managerModules],
            required: ['baosys-common-api'],
        },
        {
            module: 'examples/notes/baosys-notes/baosys-notes-service',
            banned: [...reactive, ...managerModules],
            required: ['baosys-common-resource', 'spring-webmvc'],
        },
        {
            module: 'examples/notes/baosys-notes-web',
            banned: [...servlet, ...managerModules],
            required: ['baosys-common-gateway', 'spring-webflux'],
        },
    );
}

function escapeRegExp(value) {
    return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

for (const check of checks) {
    const reportPath = path.join(repoRoot, check.module, 'target', 'dependency-isolation.txt');
    if (!fs.existsSync(reportPath)) {
        console.error(`Missing dependency report: ${reportPath}`);
        process.exit(1);
    }
    const lines = fs.readFileSync(reportPath, 'utf8')
        .split(/\r?\n/)
        .map(line => line.trimEnd())
        .filter(line => line.length > 0);
    // Skip the project coordinate on the first line.
    const dependencies = lines.slice(1);
    const tree = dependencies.join('\n');

    if (check.empty && dependencies.length > 0) {
        console.error(`${check.module} must have no runtime dependencies.`);
        process.exit(1);
    }
    for (const artifact of [...check.banned, ...retired]) {
        const pattern = new RegExp(`:${escapeRegExp(artifact)}:`);
        if (pattern.test(tree)) {
            console.error(`${check.module} unexpectedly depends on ${artifact}.`);
            process.exit(1);
        }
    }
    for (const artifact of check.required) {
        const pattern = new RegExp(`:${escapeRegExp(artifact)}:`);
        if (!pattern.test(tree)) {
            console.error(`${check.module} is missing ${artifact}.`);
            process.exit(1);
        }
    }
    console.log(`PASS ${check.module}`);
}
