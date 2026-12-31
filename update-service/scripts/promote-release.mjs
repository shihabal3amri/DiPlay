#!/usr/bin/env node
// Set one existing release snapshot as the channel's current (delivered) version.
// Mirrors the admin "设为当前版本" action: demotes the previous snapshot, marks the
// target enabled+published, moves latest.json and rebuilds the derived objects.
import { parseArgs } from "node:util";
import { pathToFileURL } from "node:url";
import { GetObjectCommand, PutObjectCommand } from "@aws-sdk/client-s3";
import { rebuildDerived } from "./derived.mjs";
import { createKvClient } from "./kv-rest.mjs";

const SLUG = /^[a-z0-9][a-z0-9-]{0,63}$/;
const RELEASE_KEY = /^[^\u0000-\u001f\u007f/\\]{1,200}$/;

function releaseKeyOf(manifest) {
  return manifest.versionName ?? manifest.version;
}

async function getJson(client, bucket, key) {
  try {
    const response = await client.send(new GetObjectCommand({ Bucket: bucket, Key: key }));
    return JSON.parse(await response.Body.transformToString());
  } catch (error) {
    if (error?.name === "NoSuchKey" || error?.$metadata?.httpStatusCode === 404) return null;
    throw error;
  }
}

async function putJson(client, bucket, key, value) {
  await client.send(new PutObjectCommand({
    Bucket: bucket,
    Key: key,
    Body: Buffer.from(`${JSON.stringify(value, null, 2)}\n`, "utf8"),
    ContentType: "application/json; charset=utf-8",
    CacheControl: "no-store",
  }));
}

export async function promoteRelease({ client, metaBucket, appId, platform, channel, releaseKey }) {
  const prefix = `apps/${appId}/${platform}/${channel}`;
  const snapshotKey = `${prefix}/releases/${releaseKey}.json`;
  const latestKey = `${prefix}/latest.json`;

  const target = await getJson(client, metaBucket, snapshotKey);
  if (!target) throw new Error(`release snapshot not found: ${snapshotKey}`);

  const previous = await getJson(client, metaBucket, latestKey);
  if (previous && releaseKeyOf(previous) !== releaseKey) {
    const previousKey = `${prefix}/releases/${releaseKeyOf(previous)}.json`;
    const previousSnapshot = await getJson(client, metaBucket, previousKey);
    if (previousSnapshot) {
      await putJson(client, metaBucket, previousKey, {
        ...previousSnapshot,
        management: {
          ...(previousSnapshot.management ?? { enabled: false, mode: "all", notes: "" }),
          enabled: false,
        },
      });
    }
  }

  const delivered = {
    ...target,
    management: {
      ...(target.management ?? { enabled: false, mode: "all", notes: "" }),
      enabled: true,
      published: true,
    },
  };
  await putJson(client, metaBucket, snapshotKey, delivered);
  await putJson(client, metaBucket, latestKey, delivered);
  await rebuildDerived({ client, metaBucket, appId, platform, channel });
  return { releaseKey, previousReleaseKey: previous ? releaseKeyOf(previous) : null };
}

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(1);
}

function requireValue(name, value) {
  if (!value || value.trim() === "") fail(`${name} is required`);
  return value.trim();
}

async function main() {
  const { values } = parseArgs({
    options: {
      app: { type: "string", default: "diplay" },
      platform: { type: "string", default: "android" },
      channel: { type: "string" },
      "release-key": { type: "string" },
      "namespace-id": { type: "string" },
      "account-id": { type: "string" },
      help: { type: "boolean", short: "h", default: false },
    },
  });

  if (values.help) {
    console.log(`
Promote an existing release snapshot to the channel's current version.

Required:
  --channel <name>         Update channel, for example alpha
  --release-key <key>      Release snapshot key (versionName), for example 0.6.7-alpha.01

Optional:
  --app <id>               Default: diplay
  --platform <name>        Default: android
  --namespace-id <id>      Default: KV_NAMESPACE_ID
  --account-id <id>        Default: CLOUDFLARE_ACCOUNT_ID

Credentials:
  CLOUDFLARE_API_TOKEN (Workers KV Storage Edit)

Writes:
  apps/{app}/{platform}/{channel}/releases/{release-key}.json
  apps/{app}/{platform}/{channel}/latest.json
  derived objects rebuilt for the channel
`);
    process.exit(0);
  }

  const app = requireValue("--app", values.app);
  const platform = requireValue("--platform", values.platform);
  const channel = requireValue("--channel", values.channel);
  const releaseKey = requireValue("--release-key", values["release-key"]);
  for (const [name, value] of [
    ["app", app],
    ["platform", platform],
    ["channel", channel],
  ]) {
    if (!SLUG.test(value)) fail(`invalid ${name}: ${value}`);
  }
  if (!RELEASE_KEY.test(releaseKey) || releaseKey === "." || releaseKey === "..") {
    fail(`invalid --release-key: ${releaseKey}`);
  }

  const accountId = requireValue(
    "--account-id or CLOUDFLARE_ACCOUNT_ID",
    values["account-id"] ?? process.env.CLOUDFLARE_ACCOUNT_ID ?? process.env.R2_ACCOUNT_ID ?? process.env.CF_ACCOUNT_ID,
  );
  const namespaceId = requireValue(
    "--namespace-id or KV_NAMESPACE_ID",
    values["namespace-id"] ?? process.env.KV_NAMESPACE_ID,
  );
  const token = requireValue("CLOUDFLARE_API_TOKEN", process.env.CLOUDFLARE_API_TOKEN);
  const client = createKvClient({ accountId, namespaceId, token });

  try {
    const result = await promoteRelease({
      client,
      metaBucket: "kv",
      appId: app,
      platform,
      channel,
      releaseKey,
    });
    console.log(`Promoted ${app}/${platform}/${channel} -> ${result.releaseKey}`);
  } catch (error) {
    fail(error instanceof Error ? error.message : String(error));
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await main();
}
