// Cloudflare KV REST client that speaks the S3 command objects used by the
// publisher scripts. Large artifacts are split into chunks below KV's 25 MiB
// value limit; the public Functions stream those chunks back as one file.
export const KV_ASSET_DESCRIPTOR_SUFFIX = ".__kv-asset.json";
export const KV_ASSET_CHUNK_INFIX = ".__kv-asset.";
export const KV_ASSET_CHUNK_BYTES = 20 * 1024 * 1024;
const KV_MAX_VALUE_BYTES = 25 * 1024 * 1024;

export function kvAssetDescriptorKey(key) {
  return `${key}${KV_ASSET_DESCRIPTOR_SUFFIX}`;
}

export function kvAssetChunkKey(key, index) {
  return `${key}${KV_ASSET_CHUNK_INFIX}${String(index).padStart(6, "0")}`;
}

async function toBuffer(body) {
  if (body === undefined || body === null) return Buffer.alloc(0);
  if (typeof body === "string") return Buffer.from(body);
  if (Buffer.isBuffer(body)) return body;
  if (body instanceof Uint8Array) return Buffer.from(body);
  if (body instanceof ArrayBuffer) return Buffer.from(body);
  if (typeof body.transformToByteArray === "function") {
    return Buffer.from(await body.transformToByteArray());
  }
  if (typeof body.transformToString === "function") {
    return Buffer.from(await body.transformToString());
  }
  if (typeof body[Symbol.asyncIterator] === "function") {
    const chunks = [];
    for await (const chunk of body) chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
    return Buffer.concat(chunks);
  }
  throw new TypeError("Unsupported body for KV write");
}

function missingKey(key) {
  const error = new Error(`NoSuchKey: ${key}`);
  error.name = "NoSuchKey";
  error.$metadata = { httpStatusCode: 404 };
  return error;
}

async function apiError(response, action) {
  const text = await response.text().catch(() => "");
  const error = new Error(`Cloudflare KV ${action} failed (${response.status}): ${text.slice(0, 500)}`);
  error.$metadata = { httpStatusCode: response.status };
  return error;
}

export function createKvClient({
  accountId,
  namespaceId,
  token,
  fetchImpl = fetch,
  chunkBytes = KV_ASSET_CHUNK_BYTES,
  maxValueBytes = KV_MAX_VALUE_BYTES,
}) {
  if (!accountId || !namespaceId || !token) {
    throw new Error("Cloudflare KV requires an account id, namespace id and API token");
  }
  const base = `https://api.cloudflare.com/client/v4/accounts/${accountId}/storage/kv/namespaces/${namespaceId}`;
  const encodeKey = (key) => encodeURIComponent(key);

  async function request(method, path, { query, body, contentType } = {}) {
    const url = new URL(`${base}${path}`);
    for (const [name, value] of Object.entries(query ?? {})) {
      if (value !== undefined && value !== null && value !== "") url.searchParams.set(name, String(value));
    }
    return fetchImpl(url, {
      method,
      headers: {
        authorization: `Bearer ${token}`,
        ...(contentType ? { "content-type": contentType } : {}),
      },
      body,
    });
  }

  async function getRaw(key) {
    const response = await request("GET", `/values/${encodeKey(key)}`);
    if (response.status === 404) return null;
    if (!response.ok) throw await apiError(response, `read ${key}`);
    return Buffer.from(await response.arrayBuffer());
  }

  async function putRaw(key, bytes, contentType, enforcePayloadLimit = true) {
    const limit = enforcePayloadLimit ? maxValueBytes : KV_MAX_VALUE_BYTES;
    if (bytes.byteLength > limit) throw new Error(`KV value too large for ${key}: ${bytes.byteLength}`);
    const response = await request("PUT", `/values/${encodeKey(key)}`, {
      body: bytes,
      contentType: contentType ?? "application/octet-stream",
    });
    if (!response.ok) throw await apiError(response, `write ${key}`);
  }

  async function deleteRaw(key) {
    const response = await request("DELETE", `/values/${encodeKey(key)}`);
    if (!response.ok && response.status !== 404) throw await apiError(response, `delete ${key}`);
  }

  async function listPage(prefix, cursor) {
    const response = await request("GET", "/keys", { query: { prefix, cursor, limit: "1000" } });
    if (!response.ok) throw await apiError(response, `list ${prefix}`);
    const payload = await response.json();
    if (payload.success === false) throw new Error(`Cloudflare KV list failed: ${JSON.stringify(payload.errors)}`);
    return {
      names: (payload.result ?? []).map((entry) => entry.name).filter((name) => typeof name === "string"),
      cursor: payload.result_info?.cursor || null,
    };
  }

  async function listAll(prefix) {
    const names = [];
    let cursor = null;
    const seen = new Set();
    do {
      const page = await listPage(prefix, cursor);
      names.push(...page.names);
      cursor = page.cursor;
      if (cursor && seen.has(cursor)) throw new Error(`Cloudflare KV list cursor repeated for ${prefix}`);
      if (cursor) seen.add(cursor);
    } while (cursor);
    return names;
  }

  async function removeAssetAndChunks(key) {
    const internal = await listAll(kvAssetChunkKey(key, 0).slice(0, -6));
    await Promise.all(internal.map(deleteRaw));
    await deleteRaw(key);
  }

  async function putAsset(key, bytes, contentType) {
    if (bytes.byteLength <= maxValueBytes) {
      await putRaw(key, bytes, contentType);
      return;
    }
    const prefix = kvAssetChunkKey(key, 0).slice(0, -6);
    await Promise.all((await listAll(prefix)).map(deleteRaw));
    const chunks = Math.ceil(bytes.byteLength / chunkBytes);
    for (let index = 0; index < chunks; index += 1) {
      const start = index * chunkBytes;
      const end = Math.min(bytes.byteLength, start + chunkBytes);
      await putRaw(kvAssetChunkKey(key, index), bytes.subarray(start, end), contentType);
    }
    await putRaw(
      kvAssetDescriptorKey(key),
      Buffer.from(JSON.stringify({
        schemaVersion: 1,
        key,
        size: bytes.byteLength,
        chunkSize: chunkBytes,
        chunks,
        ...(contentType ? { contentType } : {}),
      })),
      "application/json",
      false,
    );
  }

  async function getAsset(key) {
    const rawDescriptor = await getRaw(kvAssetDescriptorKey(key));
    if (rawDescriptor === null) return getRaw(key);
    const descriptor = JSON.parse(rawDescriptor.toString("utf8"));
    if (descriptor.schemaVersion !== 1 || descriptor.key !== key ||
      !Number.isSafeInteger(descriptor.chunks) || descriptor.chunks < 1) {
      throw new Error(`Invalid KV asset descriptor for ${key}`);
    }
    const chunks = await Promise.all(
      Array.from({ length: descriptor.chunks }, (_, index) => getRaw(kvAssetChunkKey(key, index))),
    );
    if (chunks.some((chunk) => chunk === null)) throw new Error(`Missing KV asset chunk for ${key}`);
    return Buffer.concat(chunks, descriptor.size);
  }

  async function deleteStoredKey(key) {
    const descriptor = await getRaw(kvAssetDescriptorKey(key));
    if (descriptor !== null) {
      await removeAssetAndChunks(key);
      return;
    }
    await deleteRaw(key);
  }

  return {
    async putValue(key, bytes, contentType) {
      await putAsset(key, Buffer.isBuffer(bytes) ? bytes : Buffer.from(bytes), contentType);
    },
    async getValue(key) {
      return getAsset(key);
    },
    async listAll(prefix) {
      return (await listAll(prefix))
        .filter((name) => !name.includes(KV_ASSET_CHUNK_INFIX) && !name.endsWith(KV_ASSET_DESCRIPTOR_SUFFIX));
    },
    async deleteValue(key) {
      await deleteStoredKey(key);
    },
    async send(command) {
      const {
        DeleteObjectCommand,
        DeleteObjectsCommand,
        GetObjectCommand,
        HeadObjectCommand,
        ListObjectsV2Command,
        PutObjectCommand,
      } = await import("@aws-sdk/client-s3");
      if (command instanceof PutObjectCommand) {
        const key = command.input.Key ?? "";
        const contentType = command.input.ContentType ?? "application/octet-stream";
        await putAsset(key, await toBuffer(command.input.Body), contentType);
        return {};
      }
      if (command instanceof GetObjectCommand) {
        const key = command.input.Key ?? "";
        const bytes = await getAsset(key);
        if (bytes === null) throw missingKey(key);
        const body = bytes;
        return {
          Body: {
            async transformToString() {
              return body.toString("utf8");
            },
            async transformToByteArray() {
              return new Uint8Array(body);
            },
            async *[Symbol.asyncIterator]() {
              yield body;
            },
          },
          ContentLength: bytes.byteLength,
          ContentType: command.input.ResponseContentType,
        };
      }
      if (command instanceof HeadObjectCommand) {
        const key = command.input.Key ?? "";
        const descriptor = await getRaw(kvAssetDescriptorKey(key));
        if (descriptor !== null) return { ContentLength: JSON.parse(descriptor.toString("utf8")).size };
        const raw = await getRaw(key);
        if (raw === null) throw missingKey(key);
        return { ContentLength: raw.byteLength };
      }
      if (command instanceof ListObjectsV2Command) {
        const prefix = command.input.Prefix ?? "";
        const page = await listPage(prefix, command.input.ContinuationToken ?? null);
        const Contents = page.names
          .filter((name) => !name.includes(KV_ASSET_CHUNK_INFIX) && !name.endsWith(KV_ASSET_DESCRIPTOR_SUFFIX))
          .map((Key) => ({ Key }));
        return {
          Contents,
          IsTruncated: Boolean(page.cursor),
          ...(page.cursor ? { NextContinuationToken: page.cursor } : {}),
        };
      }
      if (command instanceof DeleteObjectCommand) {
        await deleteStoredKey(command.input.Key ?? "");
        return {};
      }
      if (command instanceof DeleteObjectsCommand) {
        for (const object of command.input.Delete?.Objects ?? []) {
          if (object.Key) await deleteStoredKey(object.Key);
        }
        return {};
      }
      throw new Error(`Unsupported storage command: ${command?.constructor?.name ?? typeof command}`);
    },
  };
}
