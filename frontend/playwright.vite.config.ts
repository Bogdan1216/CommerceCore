import { defineConfig, mergeConfig } from 'vite';
import base from './vite.config';

export default defineConfig(async (env) => {
  const target = process.env.E2E_GATEWAY_URL ?? 'http://127.0.0.1:8087';
  if (!['http://127.0.0.1:8087', 'http://127.0.0.1:28087'].includes(target))
    throw new Error('Browser tests require an approved local Gateway.');
  const config = await base(env);
  return mergeConfig(config, {
    server: { proxy: { '^/api/v1(?:/|\\?|$)': { target, changeOrigin: false } } },
  });
});
