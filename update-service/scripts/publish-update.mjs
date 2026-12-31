#!/usr/bin/env node
import { createHash } from "node:crypto";
import { createReadStream, statSync } from "node:fs";
import { basename, resolve } from "node:path";
import { parseArgs } from "node:util";
import { rebuildDerived } from "./derived.mjs";
import { createKvClient } from "./kv-rest.mjs";

const SLUG = /^[a-z0-9][a-z0-9-]{0,63}$/;
const VERSION = /^[0-9A-Za-z][0-9A-Za-z._-]{0,127}$/;
const ASSET_CACHE = "public, max-age=31536000, immutable";
const METADATA_CACHE = "no-store";

const { values } = parseArgs({
  options: {
    app: { type: "string" },
    platform: { type: "string", default: "android" },
    channel: { type: "string", default: "stable" },
    version: { type: "string" },
    "version-name": { type: "string" },
    "version-code": { type: "string" },
    artifact: { type: "string" },
    arch: { type: "string", default: "universal" },
    "notes-url": { type: "string" },
    "enable-delivery": { type: "boolean", default: false },
    "namespace-id": { type: "string" },
    "account-id": { type: "string" },
    "verify-url": { type: "string" },
    "dry-run": { type: "boolean", default: false },
    help: { type: "boolean", short: "h", default: false },
  },
});

if (values.help) {
  console.log(`
Publish a release manifest for one app/platform/channel.

Required:
  --app <id>              Stable app id, for example diplay
  --version <version>     Release version used for keys/tags, for example 0.3.0
  --version-code <n>      Build number used by update clients, for example 98
  --artifact <file>       Local release file, usually an APK

Optional:
  --version-name <text>   Display version used for release keys, for example
                          0.3.0_凯美瑞A导航适配版_0.1.0 (defaults to --version)
  --platform <name>       Default: android
  --channel <name>        Default: stable
  --arch <name>           Default: universal
  --notes-url <url>       Release notes URL
  --enable-delivery       Publish with automatic delivery enabled (mode "all");
                          omit to keep delivery off until an admin enables it
  --namespace-id <id>     Default: KV_NAMESPACE_ID
  --account-id <id>       Default: CLOUDFLARE_ACCOUNT_ID
  --verify-url <url>      Public API URL checked after publishing
  --dry-run               Print the plan without writing KV

Credentials:
  CLOUDFLARE_API_TOKEN (Workers KV Storage Edit)

Layout:
  assets: apps/{app}/{platform}/{channel}/{versionName}/{file}
  meta:   apps/{app}/{platform}/{channel}/latest.json
          apps/{app}/{platform}/{channel}/releases/{versionName}.json
`);
  process.exit(0);
}

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(1);
}

function requireValue(name, value) {
  if (!value || value.trim() === "") fail(`${name} is required`);
  return value.trim();
}

function sha256(file) {
  return new Promise((resolveHash, reject) => {
    const hash = createHash("sha256");
    createReadStream(file)
      .on("data", (chunk) => hash.update(chunk))
      .on("error", reject)
      .on("end", () => resolveHash(hash.digest("hex")));
  });
}

function manifestJson(manifest) {
  return Buffer.from(`${JSON.stringify(manifest, null, 2)}\n`, "utf8");
}

async function put(client, key, body, contentType) {
  const { PutObjectCommand } = await import("@aws-sdk/client-s3");
  await client.send(new PutObjectCommand({ Key: key, Body: body, ContentType: contentType }));
}

const app = requireValue("--app", values.app);
const platform = requireValue("--platform", values.platform);
const channel = requireValue("--channel", values.channel);
const version = requireValue("--version", values.version);
const artifactPath = resolve(requireValue("--artifact", values.artifact));
const arch = requireValue("--arch", values.arch);

for (const [name, value] of [
  ["app", app],
  ["platform", platform],
  ["channel", channel],
]) {
  if (!SLUG.test(value)) fail(`invalid ${name}: ${value}`);
}
if (!VERSION.test(version)) fail(`invalid version: ${version}`);

const versionName = values["version-name"]?.trim();
if (
  versionName !== undefined &&
  (!versionName || versionName.length > 200 || /[\u0000-\u001f\u007f/]/.test(versionName))
) {
  fail("--version-name must be a non-empty single-line display version");
}

let versionCode;
if (values["version-code"] !== undefined) {
  versionCode = Number(values["version-code"]);
}
if (!Number.isSafeInteger(versionCode) || versionCode < 0) {
  fail("--version-code is required and must be a non-negative integer");
}

let stats;
try {
  stats = statSync(artifactPath);
} catch {
  fail(`artifact does not exist: ${artifactPath}`);
}
if (!stats.isFile()) fail(`artifact is not a file: ${artifactPath}`);

const artifactName = basename(artifactPath);
if (!/^[\p{L}\p{N}._-]+$/u.test(artifactName)) {
  fail("artifact name may contain only letters, digits, dot, underscore and dash");
}

const releaseKey = versionName || version;
if (releaseKey === "." || releaseKey === "..") fail("--version-name cannot be used as an object key");

const versionBase = `apps/${app}/${platform}/${channel}/${releaseKey}`;
const artifactKey = `${versionBase}/${artifactName}`;
const checksumsKey = `${versionBase}/SHA256SUMS.txt`;
const snapshotKey = `apps/${app}/${platform}/${channel}/releases/${releaseKey}.json`;
const latestKey = `apps/${app}/${platform}/${channel}/latest.json`;

const hash = await sha256(artifactPath);
const checksums = Buffer.from(`${hash}  ${artifactName}\n`, "utf8");
const manifest = {
  schemaVersion: 1,
  version,
  ...(versionName ? { versionName } : {}),
  versionCode,
  publishedAt: new Date().toISOString(),
  mandatory: false,
  management: { enabled: values["enable-delivery"] === true, mode: "all", notes: "" },
  ...(values["notes-url"] ? { notesUrl: values["notes-url"] } : {}),
  artifacts: [
    {
      name: artifactName,
      arch,
      key: artifactKey,
      checksumsKey,
      sha256: hash,
      size: stats.size,
    },
  ],
};
const manifestBody = manifestJson(manifest);

console.log(`App:        ${app}/${platform}/${channel}`);
console.log(`Version:    ${version} (${versionCode})${versionName ? ` / ${versionName}` : ""}`);
console.log(`Release key: ${releaseKey}`);
console.log(`Artifact:   ${artifactPath}`);
console.log(`SHA-256:    ${hash}`);
console.log(`Size:       ${stats.size}`);
console.log(`Assets key: ${artifactKey}`);
console.log(`Latest key: ${latestKey}`);

if (values["dry-run"]) {
  console.log("\nDry run: no KV writes performed.");
  process.exit(0);
}

const accountId = requireValue(
  "--account-id or CLOUDFLARE_ACCOUNT_ID",
  values["account-id"] ?? process.env.CLOUDFLARE_ACCOUNT_ID ?? process.env.CF_ACCOUNT_ID,
);
const namespaceId = requireValue(
  "--namespace-id or KV_NAMESPACE_ID",
  values["namespace-id"] ?? process.env.KV_NAMESPACE_ID,
);
const token = requireValue("CLOUDFLARE_API_TOKEN", process.env.CLOUDFLARE_API_TOKEN);
const client = createKvClient({ accountId, namespaceId, token });

await put(
  client,
  artifactKey,
  createReadStream(artifactPath),
  platform === "android" ? "application/vnd.android.package-archive" : "application/octet-stream",
);
await put(client, checksumsKey, checksums, "text/plain; charset=utf-8");
console.log("Uploaded artifact and checksums to KV.");

await put(client, snapshotKey, manifestBody, "application/json; charset=utf-8");
console.log("Uploaded the release snapshot.");

// The latest pointer is written last so clients never see a manifest before its artifacts exist.
await put(client, latestKey, manifestBody, "application/json; charset=utf-8");
console.log("Updated the latest pointer.");

await rebuildDerived({ client, metaBucket: "kv", appId: app, platform, channel });

if (values["verify-url"]) {
  let lastError;
  // KV reads can lag a write by up to about a minute at the edge.
  for (let attempt = 1; attempt <= 24; attempt += 1) {
    try {
      const response = await fetch(values["verify-url"], { headers: { accept: "application/json" } });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const body = await response.json();
      if (body.version !== version) throw new Error(`expected ${version}, got ${body.version}`);
      console.log(`Verified ${values["verify-url"]} -> ${body.version}`);
      lastError = undefined;
      break;
    } catch (error) {
      lastError = error;
      await new Promise((resolveDelay) => setTimeout(resolveDelay, 5000));
    }
  }
  if (lastError) fail(`verification failed: ${lastError.message}`);
}
