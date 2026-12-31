#!/usr/bin/env node
// Back up release snapshots and their artifacts from Workers KV to GitHub Releases.
// Each release is stored under tag v<version> (or installer-v<version>) with the
// APK, SHA256SUMS.txt, and release.json (the stored snapshot manifest).
import { createHash } from "node:crypto";
import { parseArgs } from "node:util";
import { createKvClient } from "./kv-rest.mjs";

const { values } = parseArgs({
  options: {
    app: { type: "string", default: "diplay" },
    platform: { type: "string", default: "android" },
    channels: { type: "string", default: "stable,beta,alpha" },
    repository: { type: "string" },
    token: { type: "string" },
    "tag-prefix": { type: "string", default: "v" },
    "dry-run": { type: "boolean", default: false },
    help: { type: "boolean", short: "h", default: false },
  },
});

if (values.help) {
  console.log(`
Back up every release snapshot in KV to GitHub Releases.

Required environment:
  CLOUDFLARE_ACCOUNT_ID, CLOUDFLARE_API_TOKEN, KV_NAMESPACE_ID
  GH_TOKEN or GITHUB_TOKEN (contents: write)
  GITHUB_REPOSITORY (owner/repo) unless --repository is passed

Options:
  --app <id>          Default: diplay
  --platform <name>   Default: android
  --channels <list>   Default: stable,beta,alpha
  --tag-prefix <text> Default: v (use installer-v for the installer app)
  --repository <r>    GitHub owner/repo
  --dry-run           Print what would be uploaded
`);
  process.exit(0);
}

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(1);
}

function sha256Hex(bytes) {
  return createHash("sha256").update(bytes).digest("hex");
}

const app = values.app;
const platform = values.platform;
const channels = values.channels.split(",").map((value) => value.trim()).filter(Boolean);
const tagPrefix = values["tag-prefix"];
const repository = values.repository ?? process.env.GITHUB_REPOSITORY;
const githubToken = values.token ?? process.env.GH_TOKEN ?? process.env.GITHUB_TOKEN;
const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const namespaceId = process.env.KV_NAMESPACE_ID;
const cloudflareToken = process.env.CLOUDFLARE_API_TOKEN;
const dryRun = values["dry-run"] === true;

if (!repository) fail("GITHUB_REPOSITORY or --repository is required");
if (!githubToken) fail("GH_TOKEN or GITHUB_TOKEN is required");
if (!accountId || !namespaceId || !cloudflareToken) {
  fail("CLOUDFLARE_ACCOUNT_ID, KV_NAMESPACE_ID and CLOUDFLARE_API_TOKEN are required");
}
if (!/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(repository)) fail("invalid repository");
if (!/^[a-z0-9][a-z0-9-]{0,63}$/.test(app) || !/^[a-z0-9][a-z0-9-]{0,63}$/.test(platform)) {
  fail("invalid app or platform");
}
if (!channels.length) fail("at least one channel is required");

const kv = createKvClient({ accountId, namespaceId, token: cloudflareToken });
const userAgent = "diplay-release-backup";
let failures = 0;
let uploads = 0;
let skipped = 0;

async function github(path, { method = "GET", body, contentType } = {}) {
  const response = await fetch(`https://api.github.com/repos/${repository}${path}`, {
    method,
    headers: {
      authorization: `Bearer ${githubToken}`,
      accept: "application/vnd.github+json",
      "user-agent": userAgent,
      ...(contentType ? { "content-type": contentType } : {}),
    },
    body,
  });
  if (response.status === 204) return null;
  if (!response.ok) {
    const text = await response.text().catch(() => "");
    const error = new Error(`GitHub ${method} ${path} failed (${response.status}): ${text.slice(0, 400)}`);
    error.status = response.status;
    throw error;
  }
  const text = await response.text();
  return text ? JSON.parse(text) : null;
}

async function ensureRelease(tag, { title, body, prerelease, target }) {
  try {
    return await github(`/releases/tags/${encodeURIComponent(tag)}`);
  } catch (error) {
    if (error.status !== 404) throw error;
  }
  if (dryRun) {
    console.log(`  would create GitHub release ${tag}`);
    return { id: 0, tag_name: tag, assets: [], dry: true };
  }
  return github("/releases", {
    method: "POST",
    body: JSON.stringify({
      tag_name: tag,
      name: title,
      body,
      prerelease,
      draft: false,
      make_latest: "false",
      ...(target ? { target_commitish: target } : {}),
    }),
    contentType: "application/json",
  });
}

async function uploadAsset(release, name, bytes, contentType = "application/octet-stream") {
  const existing = (release.assets ?? []).find((asset) => asset.name === name);
  if (existing && existing.size === bytes.byteLength) {
    console.log(`  skip existing asset ${name}`);
    skipped += 1;
    return;
  }
  if (dryRun) {
    console.log(`  would upload ${name} (${bytes.byteLength} bytes)`);
    return;
  }
  if (existing) {
    await github(`/releases/assets/${existing.id}`, { method: "DELETE" });
  }
  const response = await fetch(
    `https://uploads.github.com/repos/${repository}/releases/${release.id}/assets?name=${encodeURIComponent(name)}`,
    {
      method: "POST",
      headers: {
        authorization: `Bearer ${githubToken}`,
        accept: "application/vnd.github+json",
        "content-type": contentType,
        "user-agent": userAgent,
      },
      body: bytes,
    },
  );
  if (!response.ok) {
    const text = await response.text().catch(() => "");
    throw new Error(`GitHub asset upload ${name} failed (${response.status}): ${text.slice(0, 400)}`);
  }
  const asset = await response.json();
  (release.assets ??= []).push(asset);
  uploads += 1;
  console.log(`  uploaded ${name} (${bytes.byteLength} bytes)`);
}

async function artifactBytes(artifact) {
  let bytes = await kv.getValue(artifact.key);
  if (bytes === null) {
    for (const mirror of artifact.mirrors ?? []) {
      if (typeof mirror?.url !== "string" || !mirror.url.startsWith("https://")) continue;
      try {
        const response = await fetch(mirror.url, { redirect: "follow" });
        if (!response.ok) continue;
        bytes = Buffer.from(await response.arrayBuffer());
        break;
      } catch {
        // try the next mirror
      }
    }
  }
  if (bytes === null) throw new Error(`artifact is not in KV or any mirror: ${artifact.key}`);
  const digest = sha256Hex(bytes);
  if (artifact.sha256 && digest !== artifact.sha256.toLowerCase()) {
    throw new Error(`SHA-256 mismatch for ${artifact.name}: expected ${artifact.sha256}, got ${digest}`);
  }
  if (artifact.size !== undefined && bytes.byteLength !== artifact.size) {
    throw new Error(`size mismatch for ${artifact.name}: expected ${artifact.size}, got ${bytes.byteLength}`);
  }
  return { bytes, digest };
}

async function backupSnapshot(snapshot) {
  const version = snapshot.version;
  if (typeof version !== "string" || !version) throw new Error("snapshot has no version");
  if (!Array.isArray(snapshot.artifacts) || snapshot.artifacts.length === 0) {
    throw new Error(`snapshot ${version} has no artifacts`);
  }
  const tag = `${tagPrefix}${version}`;
  const channel = snapshot.channel ?? "";
  const title = app === "diplay" ? `DiPlay ${version}` : `${app} ${version}`;
  const body = snapshot.management?.notes?.trim()
    || `Backup of ${app}/${platform} ${version} (${snapshot.versionName ?? version}).`;
  console.log(`Release ${tag} (${snapshot.versionName ?? version})`);
  const release = await ensureRelease(tag, {
    title,
    body,
    prerelease: version.includes("-alpha.") || version.includes("-beta.") || channel === "alpha" || channel === "beta",
    target: snapshot.sourceCommit,
  });

  const checksums = [];
  for (const artifact of snapshot.artifacts) {
    const { bytes, digest } = await artifactBytes(artifact);
    checksums.push(`${digest}  ${artifact.name}`);
    await uploadAsset(release, artifact.name, bytes, "application/octet-stream");
  }
  await uploadAsset(release, "SHA256SUMS.txt", Buffer.from(`${checksums.join("\n")}\n`, "utf8"), "text/plain");
  await uploadAsset(
    release,
    "release.json",
    Buffer.from(`${JSON.stringify(snapshot, null, 2)}\n`, "utf8"),
    "application/json",
  );
}

let total = 0;
for (const channel of channels) {
  const prefix = `apps/${app}/${platform}/${channel}/releases/`;
  const keys = (await kv.listAll(prefix)).filter((key) => key.endsWith(".json")).sort();
  console.log(`Channel ${app}/${platform}/${channel}: ${keys.length} snapshot(s)`);
  for (const key of keys) {
    total += 1;
    try {
      const raw = await kv.getValue(key);
      if (raw === null) throw new Error("snapshot disappeared");
      await backupSnapshot(JSON.parse(raw.toString("utf8")));
    } catch (error) {
      failures += 1;
      console.error(`  FAILED ${key}: ${error instanceof Error ? error.message : String(error)}`);
    }
  }
}
console.log(`Done: ${total} snapshot(s), ${uploads} uploaded asset(s), ${skipped} kept, ${failures} failure(s).`);
if (failures > 0) process.exit(1);
