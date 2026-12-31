import { writeFileSync } from 'node:fs';

function required(key, pattern) {
  const value = process.env[key]?.trim();
  if (!value || !pattern.test(value)) throw new Error(`Invalid or missing ${key}`);
  return value;
}

function origin(key) {
  const value = required(key, /^https:\/\//).replace(/\/+$/, '');
  const url = new URL(value);
  if (value !== url.origin || url.port || url.hostname.endsWith('.invalid')) {
    throw new Error(`${key} must be a public HTTPS origin`);
  }
  return value;
}

const name = required('PAGES_PROJECT', /^[a-z0-9][a-z0-9-]*$/);
const updateApiBase = origin('UPDATE_API_BASE');
const assetBaseUrl = process.env.ASSET_BASE_URL?.trim()
  ? origin('ASSET_BASE_URL')
  : updateApiBase;
const namespaceId = required('KV_NAMESPACE_ID', /^[0-9a-f]{32}$/);

const config = {
  name,
  pages_build_output_dir: 'dist',
  compatibility_date: '2026-05-03',
  vars: {
    UPDATE_API_BASE: updateApiBase,
    ASSET_BASE_URL: assetBaseUrl,
    ASSET_MIRROR_MODE: 'cnb-first',
    ADMIN_USERNAME: 'admin',
  },
  kv_namespaces: [
    { binding: 'META', id: namespaceId },
    { binding: 'RELEASE_ASSETS', id: namespaceId },
    { binding: 'RATE_KV', id: namespaceId },
  ],
};
writeFileSync(new URL('../wrangler.json', import.meta.url), JSON.stringify(config, null, 2) + '\n');
console.log(`Configured Pages project ${name} at ${config.vars.UPDATE_API_BASE}`);
