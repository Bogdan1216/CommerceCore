import { mkdtemp, readFile, readdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const frontend = fileURLToPath(new URL('..', import.meta.url));
const temporary = await mkdtemp(join(tmpdir(), 'commercecore-security-'));
const publicKey = 'pk_test_SYNTHETICPUBLICBUILDCHECK';
const secrets = Object.fromEntries(
    [
        'STRIPE_SECRET_KEY',
        'STRIPE_WEBHOOK_SECRET',
        'POSTGRES_PASSWORD',
        'IDENTITY_JWT_PRIVATE_KEY',
        'OAUTH_CLIENT_SECRET',
        'SMTP_PASSWORD',
        'GITHUB_TOKEN',
        'OPENAI_API_KEY',
        'GEMINI_API_KEY',
    ].map((name, index) => [name, `SYNTHETIC_FORBIDDEN_BUILD_VALUE_${index}_7a841c392bd6`]),
);
const environment = { ...process.env, ...secrets, VITE_STRIPE_PUBLISHABLE_KEY: publicKey };

function build(env, directory) {
    return spawnSync(
        process.execPath,
        [
            join(frontend, 'node_modules/vite/bin/vite.js'),
            'build',
            '--outDir',
            directory,
            '--emptyOutDir',
        ],
        {
            cwd: frontend,
            env,
            encoding: 'utf8',
            timeout: 60_000,
        },
    );
}
async function files(directory) {
    const paths = [];
    for (const entry of await readdir(directory, { withFileTypes: true })) {
        const path = join(directory, entry.name);
        paths.push(...(entry.isDirectory() ? await files(path) : [path]));
    }
    return paths;
}
try {
    const { resolveConfig } = await import('vite');
    const configuration = await resolveConfig({ root: frontend, logLevel: 'silent' }, 'serve');
    if (configuration.server.forwardConsole.enabled)
        throw new Error('Browser diagnostics must not be forwarded to the development terminal.');
    const output = join(temporary, 'valid');
    if (build(environment, output).status !== 0)
        throw new Error(
            'Synthetic production build failed; inspect local configuration without printing credentials.',
        );
    const artifacts = await files(output);
    const content = (await Promise.all(artifacts.map((path) => readFile(path, 'utf8')))).join('\n');
    if (!content.includes(publicKey))
        throw new Error('Public-key positive control was not embedded.');
    if (Object.values(secrets).some((value) => content.includes(value)))
        throw new Error('Forbidden synthetic server value reached a browser artifact.');
    if (artifacts.some((path) => path.endsWith('.map')))
        throw new Error('Unexpected production source maps.');
    for (const [index, override] of [
        { VITE_STRIPE_PUBLISHABLE_KEY: 'sk_test_SYNTHETICCONFIDENTIAL' },
        { VITE_STRIPE_PUBLISHABLE_KEY: 'whsec_SYNTHETICCONFIDENTIAL' },
        { VITE_STRIPE_PUBLISHABLE_KEY: 'pk_live_SYNTHETICPUBLIC' },
        { VITE_SERVER_SECRET: 'SYNTHETIC_UNAPPROVED_PUBLIC_VALUE' },
    ].entries()) {
        const rejected = build(
            { ...environment, ...override },
            join(temporary, `rejected-${index}`),
        );
        if (rejected.status === 0)
            throw new Error('Unsafe public environment configuration was accepted.');
        if (
            rejected.error ||
            rejected.status === null ||
            ![
                'Only the documented public Stripe test publishable key',
                'Frontend Stripe configuration requires a test publishable key',
            ].some((message) => `${rejected.stdout}${rejected.stderr}`.includes(message))
        )
            throw new Error('Expected public-configuration rejection was not verified.');
        if (
            Object.values(override).some((value) =>
                `${rejected.stdout}${rejected.stderr}`.includes(value),
            )
        )
            throw new Error('Rejected configuration value was printed by the build.');
    }
    console.log(
        `PASS: ${artifacts.length} production artifacts exclude synthetic server secrets; public-key control present; no source maps; 4 unsafe configurations rejected without value disclosure; browser diagnostic forwarding disabled.`,
    );
} finally {
    if (
        dirname(resolve(temporary)) !== resolve(tmpdir()) ||
        !basename(temporary).startsWith('commercecore-security-')
    )
        throw new Error('Unexpected temporary directory; cleanup refused.');
    await rm(temporary, { recursive: true, force: true });
}
