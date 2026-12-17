#!/usr/bin/env node
'use strict';

// Generate a new independent BaoSys subsystem skeleton from examples/notes.
// Usage:
//   node scripts/init-subsystem.cjs --code CRM --slug crm [options]
// Options:
//   --code <SYS_CODE>         Required. System permission code, matches ^[A-Z][A-Z0-9_]*$
//   --slug <slug>             Required. Module/path slug, matches ^[a-z][a-z0-9-]*$
//   --name-zh <text>          Optional. Chinese display name (default: <CODE> 子系统)
//   --name-en <text>          Optional. English display name (default: <Pascal> Subsystem)
//   --service-port <port>     Optional. Resource service port (default: 9093)
//   --web-port <port>         Optional. WebFlux gateway port (default: 8083)
//   --ui-port <port>          Optional. Vite dev server port (default: 5176)
//   --out-dir <dir>           Optional. Target parent directory (default: repo root)
//   --dry-run                 Optional. Validate arguments and print planned files without writing

const fs = require('node:fs');
const path = require('node:path');

const REPO_ROOT = path.resolve(__dirname, '..');
const TEMPLATE_ROOT = path.join(REPO_ROOT, 'examples', 'notes');

const RESERVED_CODES = new Set(['MGR', 'AI', 'DEMO']);
const RESERVED_SLUGS = new Set(['manager', 'ai', 'notes', 'common']);

const SKIP_DIRS = new Set(['target', 'node_modules', 'dist', '.git']);
const SKIP_FILES = new Set(['package-lock.json']);

function printUsage() {
    console.log(
        [
            'Usage:',
            '  node scripts/init-subsystem.cjs --code <SYS_CODE> --slug <slug> [options]',
            '',
            'Options:',
            '  --code <SYS_CODE>       System code matching ^[A-Z][A-Z0-9_]*$ (e.g. CRM, ERP_V2)',
            '  --slug <slug>           Lowercase slug matching ^[a-z][a-z0-9-]*$ (e.g. crm, order-center)',
            '  --name-zh <name>        Chinese display name (default: "<CODE> 子系统")',
            '  --name-en <name>        English display name (default: "<Pascal> Subsystem")',
            '  --service-port <port>   Resource service port (default: 9093)',
            '  --web-port <port>       WebFlux gateway port (default: 8083)',
            '  --ui-port <port>        Vite dev port (default: 5176)',
            '  --out-dir <path>        Output parent directory (default: repository root)',
            '  --dry-run               Preview generated paths without writing files',
            '  -h, --help              Show this help message',
        ].join('\n')
    );
}

function parsePort(name, raw, fallback) {
    if (raw === undefined) return fallback;
    if (!/^\d+$/.test(raw)) {
        throw new Error(`Invalid ${name}: ${raw} (must be an integer between 1024 and 65535)`);
    }
    const port = Number(raw);
    if (port < 1024 || port > 65535) {
        throw new Error(`Invalid ${name}: ${raw} (must be between 1024 and 65535)`);
    }
    return port;
}

function toPascalCase(slug) {
    return slug
        .split('-')
        .filter(Boolean)
        .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
        .join('');
}

function parseArgs(argv) {
    const opts = { dryRun: false };
    for (let i = 0; i < argv.length; i++) {
        const arg = argv[i];
        if (arg === '-h' || arg === '--help') {
            opts.help = true;
            return opts;
        }
        if (arg === '--dry-run') {
            opts.dryRun = true;
            continue;
        }
        const next = argv[i + 1];
        if (!arg.startsWith('--') || next === undefined || next.startsWith('--')) {
            throw new Error(`Missing or invalid value for argument: ${arg}`);
        }
        i++;
        switch (arg) {
            case '--code':
                opts.code = next.trim();
                break;
            case '--slug':
                opts.slug = next.trim();
                break;
            case '--name-zh':
                opts.nameZh = next.trim();
                break;
            case '--name-en':
                opts.nameEn = next.trim();
                break;
            case '--service-port':
                opts.servicePort = next.trim();
                break;
            case '--web-port':
                opts.webPort = next.trim();
                break;
            case '--ui-port':
                opts.uiPort = next.trim();
                break;
            case '--out-dir':
                opts.outDir = path.resolve(next.trim());
                break;
            default:
                throw new Error(`Unknown argument: ${arg}`);
        }
    }

    if (!opts.code) throw new Error('Missing required option: --code');
    if (!opts.slug) throw new Error('Missing required option: --slug');
    if (!/^[A-Z][A-Z0-9_]*$/.test(opts.code)) {
        throw new Error(`Invalid --code "${opts.code}": must match ^[A-Z][A-Z0-9_]*$`);
    }
    if (RESERVED_CODES.has(opts.code)) {
        throw new Error(`--code "${opts.code}" conflicts with a built-in subsystem code`);
    }
    if (!/^[a-z][a-z0-9-]*$/.test(opts.slug)) {
        throw new Error(`Invalid --slug "${opts.slug}": must match ^[a-z][a-z0-9-]*$`);
    }
    if (RESERVED_SLUGS.has(opts.slug)) {
        throw new Error(`--slug "${opts.slug}" conflicts with a built-in module slug`);
    }

    const servicePort = parsePort('--service-port', opts.servicePort, 9093);
    const webPort = parsePort('--web-port', opts.webPort, 8083);
    const uiPort = parsePort('--ui-port', opts.uiPort, 5176);
    if (new Set([servicePort, webPort, uiPort]).size !== 3) {
        throw new Error('Service, web, and UI ports must be distinct');
    }

    const pascal = toPascalCase(opts.slug);
    const javaPkg = opts.slug.replace(/-/g, '');
    const schema = opts.slug.replace(/-/g, '_');
    const upperSlug = opts.slug.toUpperCase().replace(/-/g, '_');

    return {
        code: opts.code,
        slug: opts.slug,
        pascal,
        javaPkg,
        schema,
        upperSlug,
        shortName: opts.code.slice(0, 4),
        nameZh: opts.nameZh || `${opts.code} 子系统`,
        nameEn: opts.nameEn || `${pascal} Subsystem`,
        servicePort,
        webPort,
        uiPort,
        outDir: opts.outDir || REPO_ROOT,
        dryRun: opts.dryRun,
    };
}

function transformRelativePath(relPosix, cfg) {
    let out = relPosix;
    out = out.replace(/^baosys-notes-web\//, `baosys-${cfg.slug}-web/`);
    out = out.replace(/^baosys-notes-ui\//, `baosys-${cfg.slug}-ui/`);
    out = out.replace(/^baosys-notes\/baosys-notes-api\//, `baosys-${cfg.slug}/baosys-${cfg.slug}-api/`);
    out = out.replace(/^baosys-notes\/baosys-notes-service\//, `baosys-${cfg.slug}/baosys-${cfg.slug}-service/`);
    out = out.replace(/^baosys-notes\//, `baosys-${cfg.slug}/`);

    out = out.replace(/\/java\/baosys\/notesweb\//, `/java/baosys/${cfg.javaPkg}web/`);
    out = out.replace(/\/java\/baosys\/notes\//, `/java/baosys/${cfg.javaPkg}/`);
    out = out.replace(/\/V1__init_notes\.sql$/, `/V1__init_${cfg.schema}.sql`);

    out = out.replace(/\/NotesApplication\.java$/, `/${cfg.pascal}Application.java`);
    out = out.replace(/\/NotesWebApplication\.java$/, `/${cfg.pascal}WebApplication.java`);
    out = out.replace(/\/NotesDependencyIsolationTest\.java$/, `/${cfg.pascal}DependencyIsolationTest.java`);
    out = out.replace(/\/NotesWebDependencyIsolationTest\.java$/, `/${cfg.pascal}WebDependencyIsolationTest.java`);
    out = out.replace(/\/NotesIntegrationTest\.java$/, `/${cfg.pascal}IntegrationTest.java`);
    out = out.replace(/\/DemoLayout\.vue$/, `/${cfg.pascal}Layout.vue`);
    return out;
}

function transformContent(content, relPosix, cfg) {
    let out = content;

    // 1. Adjust parent POM and common-ui relative paths (from examples/notes/* up to repo root).
    if (relPosix.endsWith('/pom.xml')) {
        out = out.replace(/<relativePath>\.\.\/\.\.\/\.\.\/\.\.\/pom\.xml<\/relativePath>/g, '<relativePath>../../pom.xml</relativePath>');
        out = out.replace(/<relativePath>\.\.\/\.\.\/\.\.\/pom\.xml<\/relativePath>/g, '<relativePath>../pom.xml</relativePath>');
        out = out.replace(/BaoSys Notes Example/g, `BaoSys ${cfg.pascal}`);
        out = out.replace(/BaoSys notes example/g, `BaoSys ${cfg.pascal}`);
        out = out.replace(/Minimal second subsystem/g, `${cfg.pascal} subsystem`);
    }
    if (relPosix === 'baosys-notes-ui/package.json') {
        out = out.replace('"file:../../../baosys-common-ui"', '"file:../baosys-common-ui"');
    }
    if (relPosix === 'baosys-notes-ui/tsconfig.json') {
        out = out.replace(/"ES2020"/g, '"ES2022"');
        out = out.replace('"moduleResolution": "bundler"', '"moduleResolution": "Bundler"');
    }

    // 2. Module names, paths, schemas, env prefixes, and packages.
    out = out.replace(/baosys-notes-service/g, `baosys-${cfg.slug}-service`);
    out = out.replace(/baosys-notes-api/g, `baosys-${cfg.slug}-api`);
    out = out.replace(/baosys-notes-web/g, `baosys-${cfg.slug}-web`);
    out = out.replace(/baosys-notes-ui/g, `baosys-${cfg.slug}-ui`);
    out = out.replace(/baosys-notes/g, `baosys-${cfg.slug}`);

    out = out.replace(/baosys\.notesweb/g, `baosys.${cfg.javaPkg}web`);
    out = out.replace(/baosys\.notes/g, `baosys.${cfg.javaPkg}`);

    out = out.replace(/flyway_schema_history_notes/g, `flyway_schema_history_${cfg.schema}`);
    out = out.replace(/NOTES_/g, `${cfg.upperSlug}_`);
    out = out.replace(/\$\{([^:}]+_DB_SCHEMA):notes\}/g, `\${$1:${cfg.schema}}`);

    // 3. Java main/test classes & Vue layout/display strings.
    out = out.replace(/\bNotesWebDependencyIsolationTest\b/g, `${cfg.pascal}WebDependencyIsolationTest`);
    out = out.replace(/\bNotesDependencyIsolationTest\b/g, `${cfg.pascal}DependencyIsolationTest`);
    out = out.replace(/\bNotesWebApplication\b/g, `${cfg.pascal}WebApplication`);
    out = out.replace(/\bNotesApplication\b/g, `${cfg.pascal}Application`);
    out = out.replace(/\bNotesIntegrationTest\b/g, `${cfg.pascal}IntegrationTest`);
    out = out.replace(/\bDemoLayout\b/g, `${cfg.pascal}Layout`);

    // 4. System code, ports, and UI titles.
    out = out.replace(/\bDEMO\b/g, cfg.code);
    out = out.replace(/\b9091\b/g, String(cfg.servicePort));
    out = out.replace(/\b8081\b/g, String(cfg.webPort));
    out = out.replace(/\b5174\b/g, String(cfg.uiPort));

    if (relPosix === 'baosys-notes-ui/src/layouts/DemoLayout.vue') {
        out = out.replace('app-short-name="N"', `app-short-name="${cfg.shortName}"`);
    }
    if (relPosix === 'baosys-notes-ui/src/i18n/locales/zh-CN.ts') {
        out = out.replace("subsystemName: '示例便笺'", `subsystemName: '${cfg.nameZh}'`);
        out = out.replace("name: 'NOTES'", `name: '${cfg.code}'`);
        out = out.replace("shortName: 'N'", `shortName: '${cfg.shortName}'`);
    }
    if (relPosix === 'baosys-notes-ui/src/i18n/locales/en-US.ts') {
        out = out.replace(/subsystemName:\s*'[^']*'/, `subsystemName: '${cfg.nameEn}'`);
        out = out.replace("name: 'NOTES'", `name: '${cfg.code}'`);
        out = out.replace("shortName: 'N'", `shortName: '${cfg.shortName}'`);
    }
    if (relPosix === 'baosys-notes-ui/index.html') {
        out = out.replace(/<title>[^<]*<\/title>/, `<title>BaoSys - ${cfg.nameEn}</title>`);
    }

    return out;
}

function collectTemplateFiles(rootDir) {
    const subdirs = ['baosys-notes', 'baosys-notes-web', 'baosys-notes-ui'];
    const result = [];

    function walk(dir) {
        for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
            if (entry.isDirectory()) {
                if (SKIP_DIRS.has(entry.name)) continue;
                walk(path.join(dir, entry.name));
            } else {
                if (SKIP_FILES.has(entry.name) || entry.name.endsWith('.log')) continue;
                const full = path.join(dir, entry.name);
                const relPosix = path.relative(rootDir, full).replace(/\\/g, '/');
                result.push({ full, relPosix });
            }
        }
    }

    for (const sub of subdirs) {
        walk(path.join(rootDir, sub));
    }
    return result;
}

function buildDockerFiles(cfg) {
    const serviceDockerfile = [
        'ARG BASE_IMAGE=eclipse-temurin:25-jre',
        'FROM ${BASE_IMAGE}',
        '',
        `WORKDIR /baosys-${cfg.slug}`,
        `COPY target/baosys-${cfg.slug}.jar app.jar`,
        '',
        'ENV TZ=Asia/Shanghai',
        'ENV JAVA_OPTS="-Xms512m -Xmx512m"',
        'ENV ARGS=""',
        `EXPOSE ${cfg.servicePort}`,
        '',
        'ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar $ARGS"]',
        '',
    ].join('\n');

    const webDockerfile = [
        'ARG BASE_IMAGE=eclipse-temurin:25-jre',
        'FROM ${BASE_IMAGE}',
        '',
        `WORKDIR /baosys-${cfg.slug}-web`,
        `COPY target/baosys-${cfg.slug}-web.jar app.jar`,
        '',
        'ENV TZ=Asia/Shanghai',
        'ENV JAVA_OPTS="-Xms512m -Xmx512m"',
        'ENV ARGS=""',
        `EXPOSE ${cfg.webPort}`,
        '',
        'ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar $ARGS"]',
        '',
    ].join('\n');

    return [
        {
            relPosix: `baosys-${cfg.slug}/baosys-${cfg.slug}-service/Dockerfile`,
            content: serviceDockerfile,
        },
        {
            relPosix: `baosys-${cfg.slug}/baosys-${cfg.slug}-service/.dockerignore`,
            content: `*\n!target/baosys-${cfg.slug}.jar\n`,
        },
        {
            relPosix: `baosys-${cfg.slug}-web/Dockerfile`,
            content: webDockerfile,
        },
        {
            relPosix: `baosys-${cfg.slug}-web/.dockerignore`,
            content: `*\n!target/baosys-${cfg.slug}-web.jar\n`,
        },
    ];
}

function printNextSteps(cfg) {
    console.log('');
    console.log('=== 下一步基座登记清单（共 3~4 处） ===');
    console.log('');
    console.log('1. 根 pom.xml（<modules> 与 <dependencyManagement>）：');
    console.log(`   <module>baosys-${cfg.slug}</module>`);
    console.log(`   <module>baosys-${cfg.slug}-web</module>`);
    console.log('');
    console.log('2. 根 baosys-systems.yml（在 baosys.systems 下追加，随后重启 manager）：');
    console.log(`    - system-type: ${cfg.code}`);
    console.log(`      ui-base-url: "\${${cfg.upperSlug}_UI_BASE_URL:\${BASE_URL:http://localhost:${cfg.webPort}}/baosys-${cfg.slug}/}"`);
    console.log('      home-path: /');
    console.log(`      name: { zh-CN: ${cfg.nameZh}, en-US: ${cfg.nameEn} }`);
    console.log('      permissions:');
    console.log(`        - code: ${cfg.code}:note:list`);
    console.log('          name: { zh-CN: 查看示例列表, en-US: View items }');
    console.log(`        - code: ${cfg.code}:note:create`);
    console.log('          name: { zh-CN: 新建示例记录, en-US: Create items }');
    console.log('');
    console.log('3. scripts/check-dependency-isolation.cjs：追加 api / service / web 隔离断言。');
    console.log('');
    console.log('4. 初始化前端锁文件并验证：');
    console.log(`   npm --prefix baosys-${cfg.slug}-ui install`);
    console.log(`   npm --prefix baosys-${cfg.slug}-ui run build`);
    console.log(`   mvn -B verify -pl baosys-${cfg.slug}/baosys-${cfg.slug}-service,baosys-${cfg.slug}-web -am -Dskip.frontend=true`);
}

function generateSubsystem(cfg) {
    const topDirs = [
        path.join(cfg.outDir, `baosys-${cfg.slug}`),
        path.join(cfg.outDir, `baosys-${cfg.slug}-web`),
        path.join(cfg.outDir, `baosys-${cfg.slug}-ui`),
    ];
    for (const dir of topDirs) {
        if (fs.existsSync(dir)) {
            throw new Error(`Target directory already exists: ${dir}`);
        }
    }

    const templateFiles = collectTemplateFiles(TEMPLATE_ROOT);
    const planned = templateFiles.map(({ full, relPosix }) => {
        const targetRel = transformRelativePath(relPosix, cfg);
        const raw = fs.readFileSync(full, 'utf8');
        return {
            targetRel,
            targetPath: path.join(cfg.outDir, targetRel),
            content: transformContent(raw, relPosix, cfg),
        };
    });

    for (const dockerFile of buildDockerFiles(cfg)) {
        planned.push({
            targetRel: dockerFile.relPosix,
            targetPath: path.join(cfg.outDir, dockerFile.relPosix),
            content: dockerFile.content,
        });
    }

    if (!cfg.dryRun) {
        for (const item of planned) {
            fs.mkdirSync(path.dirname(item.targetPath), { recursive: true });
            fs.writeFileSync(item.targetPath, item.content, 'utf8');
        }
    }

    return planned;
}

if (require.main === module) {
    try {
        const cfg = parseArgs(process.argv.slice(2));
        if (cfg.help) {
            printUsage();
            process.exit(0);
        }
        const planned = generateSubsystem(cfg);
        console.log(
            `${cfg.dryRun ? '[DRY-RUN] Planned' : 'Generated'} ${planned.length} files for subsystem ${cfg.code} (baosys-${cfg.slug}) in ${cfg.outDir}`
        );
        if (cfg.dryRun) {
            for (const item of planned) {
                console.log(`  - ${item.targetRel}`);
            }
        } else {
            printNextSteps(cfg);
        }
    } catch (err) {
        console.error(`ERROR: ${err.message}`);
        console.error('Run with --help for usage.');
        process.exit(1);
    }
}

module.exports = { parseArgs, generateSubsystem };
