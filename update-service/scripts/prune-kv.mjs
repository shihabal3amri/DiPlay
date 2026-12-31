#!/usr/bin/env node
// Keep the KV namespace below a byte budget by deleting the oldest releases
// that already have a verified GitHub Releases backup. Current release pointers
// are never removed. The GitHub copy (APK, SHA256SUMS.txt, release.json) stays
// as the permanent historical backup.
import { parseArgs } from "node:util";
import { createKvClient } from "./kv-rest.mjs";
import { rebuildDerived } from "./derived.mjs";

const { values } = parseArgs({
  options: {
    "max-bytes": { type: "string", default: String(850 * 1024 * 1024) },
    repository: { type: "string" },
    token: { type: "string" },
    "dry-run": { type: "boolean", default: false },
    help: { type: "boolean", short: "h", default: false },
  },
});

if (values.help) {
  console.log(`
Prune the oldest backed-up releases from KV when its stored APK bytes exceed
the budget. A release is only deleted after its GitHub Release is verified to
contain the APK, SHA256SUMS.txt and release.json.

Options:
  --max-bytes <n>    Default: 850 MiB (leaves room below the 1 GB free KV limit)
  --repository <r>   GitHub owner/repo (default: GITHUB_REPOSITORY)
  --dry-run          Print what would be deleted

Required environment:
  CLOUDFLARE_ACCOUNT_ID, CLOUDFLARE_API_TOKEN, KV_NAMESPACE_ID
  GH_TOKEN or GITHUB_TOKEN (contents: read), GITHUB_REPOSITORY
`);
  process.exit(0);
}

const maxBytes = Number(values["max-bytes"]);
if (!Number.isSafeInteger(maxBytes) || maxBytes < 1024 * 1024) {
  console.error("error: --max-bytes must be a byte count of at least 1 MiB");
  process.exit(1);
}
const repository = values.repository ?? process.env.GITHUB_REPOSITORY;
const githubToken = values.token ?? process.env.GH_TOKEN ?? process.env.GITHUB_TOKEN;
const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const namespaceId = process.env.KV_NAMESPACE_ID;
const cloudflareToken = process.env.CLOUDFLARE_API_TOKEN;
const dryRun = values["dry-run"] === true;
if (!repository || !githubToken) {
  console.error("error: GITHUB_REPOSITORY and GH_TOKEN/GITHUB_TOKEN are required");
  process.exit(1);
}
if (!accountId || !namespaceId || !cloudflareToken) {
  console.error("error: CLOUDFLARE_ACCOUNT_ID, KV_NAMESPACE_ID and CLOUDFLARE_API_TOKEN are required");
  process.exit(1);
}

const kv = createKvClient({ accountId, namespaceId, token: cloudflareToken });
const userAgent = "diplay-kv-prune";

async function github(path) {
  const response = await fetch(`https://api.github.com/repos/${repository}${path}`, {
    headers: {
      authorization: `Bearer ${githubToken}`,
      accept: "application/vnd.github+json",
      "user-agent": userAgent,
    },
  });
  if (response.status === 404) return null;
  if (!response.ok) {
    const text = await response.text().catch(() => "");
    throw new Error(`GitHub GET ${path} failed (${response.status}): ${text.slice(0, 300)}`);
  }
  return response.json();
}

async function readJson(key) {
  const raw = await kv.getValue(key);
  if (raw === null) return null;
  try {
    return JSON.parse(raw.toString("utf8"));
  } catch {
    return null;
  }
}

function releaseTag(appId, version) {
  return `${appId === "installer" ? "installer-" : ""}v${version}`;
}

async function githubBackupVerified(record) {
  try {
    const release = await github(`/releases/tags/${encodeURIComponent(releaseTag(record.appId, record.manifest.version))}`);
    if (!release) return { ok: false, reason: "no GitHub release" };
    const assets = new Map((release.assets ?? []).map((asset) => [asset.name, asset]));
    for (const artifact of record.manifest.artifacts ?? []) {
      const asset = assets.get(artifact.name);
      if (!asset) return { ok: false, reason: `missing asset ${artifact.name}` };
      if (artifact.size !== undefined && asset.size !== artifact.size) {
        return { ok: false, reason: `size mismatch for ${artifact.name}` };
      }
    }
    if (!assets.has("SHA256SUMS.txt") || !assets.has("release.json")) {
      return { ok: false, reason: "missing checksums or release.json" };
    }
    return { ok: true };
  } catch (error) {
    return { ok: false, reason: error instanceof Error ? error.message : String(error) };
  }
}

const snapshotKeys = (await kv.listAll("apps/")).filter((key) =>
  /^apps\/[^/]+\/[^/]+\/[^/]+\/releases\/.+\.json$/.test(key));
const records = [];
for (const key of snapshotKeys) {
  const match = /^apps\/([^/]+)\/([^/]+)\/([^/]+)\/releases\/.+\.json$/.exec(key);
  const manifest = await readJson(key);
  if (!match || !manifest || typeof manifest.version !== "string" || !Array.isArray(manifest.artifacts)) {
    console.warn(`skip unreadable snapshot ${key}`);
    continue;
  }
  const bytes = manifest.artifacts.reduce((sum, artifact) => sum + (Number.isFinite(artifact.size) ? artifact.size : 0), 0);
  records.push({
    key,
    appId: match[1],
    platform: match[2],
    channel: match[3],
    manifest,
    bytes,
    publishedAt: typeof manifest.publishedAt === "string" ? manifest.publishedAt : "",
  });
}

// Never delete a release still referenced by latest.json or latest-all.json.
const protectedVersions = new Map();
function protect(channelKey, manifest) {
  if (!manifest || typeof manifest.version !== "string") return;
  if (!protectedVersions.has(channelKey)) protectedVersions.set(channelKey, new Set());
  const versions = protectedVersions.get(channelKey);
  versions.add(manifest.version);
  if (typeof manifest.versionName === "string") versions.add(manifest.versionName);
}
const channels = new Set(records.map((record) => `${record.appId}/${record.platform}/${record.channel}`));
for (const channel of channels) {
  const [appId, platform, channelName] = channel.split("/");
  protect(channel, await readJson(`apps/${appId}/${platform}/${channelName}/latest.json`));
  const all = await readJson(`apps/${appId}/${platform}/${channelName}/latest-all.json`);
  protect(channel, all?.manifest);
  const any = appId && platform ? await readJson(`apps/${appId}/${platform}/latest-any.json`) : null;
  for (const entry of [any?.stable, any?.beta, any?.stableAll, any?.betaAll]) {
    protect(`${appId}/${platform}/${channelName}`, entry);
  }
}

let totalBytes = records.reduce((sum, record) => sum + record.bytes, 0);
console.log(`KV release storage: ${(totalBytes / 1048576).toFixed(1)} MiB; budget ${(maxBytes / 1048576).toFixed(1)} MiB`);
if (totalBytes <= maxBytes) process.exit(0);

const candidates = records
  .filter((record) => {
    const versions = protectedVersions.get(`${record.appId}/${record.platform}/${record.channel}`);
    return !versions?.has(record.manifest.version) && !versions?.has(record.manifest.versionName);
  })
  .sort((left, right) =>
    left.publishedAt.localeCompare(right.publishedAt) ||
    (left.manifest.versionCode ?? 0) - (right.manifest.versionCode ?? 0));

const affectedChannels = new Set();
let deleted = 0;
for (const record of candidates) {
  if (totalBytes <= maxBytes) break;
  const verified = await githubBackupVerified(record);
  if (!verified.ok) {
    console.warn(`keep ${record.key}: ${verified.reason}`);
    continue;
  }
  const label = `${record.appId}/${record.platform}/${record.channel} ${record.manifest.versionName ?? record.manifest.version} (${(record.bytes / 1048576).toFixed(1)} MiB)`;
  if (dryRun) {
    console.log(`would delete ${label}`);
  } else {
    for (const artifact of record.manifest.artifacts) {
      await kv.deleteValue(artifact.key);
      await kv.deleteValue(artifact.checksumsKey);
    }
    await kv.deleteValue(record.key);
    console.log(`deleted ${label}`);
  }
  totalBytes -= record.bytes;
  deleted += 1;
  affectedChannels.add(`${record.appId}/${record.platform}/${record.channel}`);
}

if (!dryRun) {
  for (const channel of affectedChannels) {
    const [appId, platform, channelName] = channel.split("/");
    await rebuildDerived({
      client: kv,
      metaBucket: "kv",
      appId,
      platform,
      channel: channelName,
      log: () => {},
    });
  }
}
console.log(`Pruned ${deleted} release(s); remaining ${(totalBytes / 1048576).toFixed(1)} MiB.`);
