#!/usr/bin/env node
// Small CI helper for reading and writing the update KV namespace without R2.
import { readFileSync, writeFileSync } from "node:fs";
import { createKvClient } from "./kv-rest.mjs";

function fail(message) {
  console.error(`error: ${message}`);
  process.exit(1);
}

const [command, ...args] = process.argv.slice(2);
const accountId = process.env.CLOUDFLARE_ACCOUNT_ID;
const namespaceId = process.env.KV_NAMESPACE_ID;
const token = process.env.CLOUDFLARE_API_TOKEN;
if (!accountId || !namespaceId || !token) {
  fail("CLOUDFLARE_ACCOUNT_ID, KV_NAMESPACE_ID and CLOUDFLARE_API_TOKEN are required");
}
const client = createKvClient({ accountId, namespaceId, token });

function values(items) {
  const result = {};
  for (let index = 0; index < items.length; index += 2) {
    if (!items[index].startsWith("--") || items[index + 1] === undefined) fail(`invalid argument: ${items[index]}`);
    result[items[index].slice(2)] = items[index + 1];
  }
  return result;
}

if (command === "put") {
  const options = values(args);
  if (!options.key || !options.file) fail("usage: kv-cli.mjs put --key <key> --file <path> [--content-type <type>]");
  const body = readFileSync(options.file);
  await client.putValue(options.key, body, options["content-type"] ?? "application/octet-stream");
  console.log(`Put ${options.key} (${body.byteLength} bytes)`);
} else if (command === "get") {
  const options = values(args);
  if (!options.key) fail("usage: kv-cli.mjs get --key <key> [--output <path>]");
  const bytes = await client.getValue(options.key);
  if (bytes === null) fail(`key not found: ${options.key}`);
  if (options.output) {
    writeFileSync(options.output, bytes);
    console.log(`Wrote ${options.key} to ${options.output}`);
  } else {
    process.stdout.write(bytes);
  }
} else if (command === "list") {
  const options = values(args);
  if (!options.prefix) fail("usage: kv-cli.mjs list --prefix <prefix>");
  const names = await client.listAll(options.prefix);
  process.stdout.write(`${JSON.stringify(names)}\n`);
} else {
  fail("usage: kv-cli.mjs <put|get|list> ...");
}
