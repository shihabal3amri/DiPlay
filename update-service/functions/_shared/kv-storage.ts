// Workers KV has no object-store API. The update service was written against
// the small R2 subset (get/head/put/delete/list), so this adapter presents a
// KV namespace with that same shape. R2 bindings and test doubles are passed
// through untouched.

export const KV_ASSET_DESCRIPTOR_SUFFIX = ".__kv-asset.json";
export const KV_ASSET_CHUNK_INFIX = ".__kv-asset.";

export function isKvNamespace(value: unknown): value is KVNamespace {
  return Boolean(value) && typeof value === "object" &&
    typeof (value as KVNamespace).getWithMetadata === "function";
}

function objectFromBytes(key: string, bytes: Uint8Array): R2ObjectBody {
  const body = new ReadableStream<Uint8Array>({
    start(controller) {
      controller.enqueue(bytes);
      controller.close();
    },
  });
  const object = {
    key,
    size: bytes.byteLength,
    etag: "",
    httpEtag: "",
    checksums: {},
    uploaded: new Date(),
    customMetadata: {},
    httpMetadata: {},
    writeHttpMetadata() {},
    body,
    bodyUsed: false,
    async text() {
      return new TextDecoder().decode(bytes);
    },
    async json() {
      return JSON.parse(new TextDecoder().decode(bytes));
    },
    async arrayBuffer() {
      return bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer;
    },
    async blob() {
      return new Blob([bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) as ArrayBuffer]);
    },
  };
  return object as unknown as R2ObjectBody;
}

async function payloadBytes(value: unknown): Promise<ArrayBuffer | ArrayBufferView | string> {
  if (typeof value === "string") return value;
  if (value instanceof ArrayBuffer) return value;
  if (ArrayBuffer.isView(value)) return value;
  if (typeof Blob !== "undefined" && value instanceof Blob) return value.arrayBuffer();
  if (value instanceof ReadableStream) return new Response(value).arrayBuffer();
  throw new TypeError("Unsupported KV value");
}

async function deleteStoredKey(kv: KVNamespace, key: string): Promise<void> {
  if (key.endsWith(".json")) {
    await kv.delete(key);
    return;
  }
  const raw = await kv.get(`${key}${KV_ASSET_DESCRIPTOR_SUFFIX}`, "text");
  if (raw) {
    const descriptor = JSON.parse(raw) as { chunks?: unknown };
    const chunks = typeof descriptor.chunks === "number" && Number.isInteger(descriptor.chunks)
      ? descriptor.chunks
      : 0;
    await Promise.all([
      kv.delete(`${key}${KV_ASSET_DESCRIPTOR_SUFFIX}`),
      ...Array.from({ length: chunks }, (_, index) =>
        kv.delete(`${key}${KV_ASSET_CHUNK_INFIX}${String(index).padStart(6, "0")}`)),
    ]);
    return;
  }
  await kv.delete(key);
}

export function kvBucket(kv: KVNamespace): R2Bucket {
  return {
    async get(key: string) {
      const value = await kv.get(key, "arrayBuffer");
      return value === null ? null : objectFromBytes(key, new Uint8Array(value));
    },
    async head(key: string) {
      const value = await kv.get(key, "arrayBuffer");
      return value === null ? null : objectFromBytes(key, new Uint8Array(value));
    },
    async put(key: string, value: unknown) {
      await kv.put(key, await payloadBytes(value));
    },
    async delete(keys: string | string[]) {
      for (const key of Array.isArray(keys) ? keys : [keys]) await deleteStoredKey(kv, key);
    },
    async list(options?: { prefix?: string; cursor?: string; limit?: number }) {
      const page = await kv.list({
        prefix: options?.prefix,
        cursor: options?.cursor,
        limit: Math.min(options?.limit ?? 1000, 1000),
      });
      return {
        objects: page.keys
          .filter(({ name }) => !name.includes(KV_ASSET_CHUNK_INFIX) && !name.endsWith(KV_ASSET_DESCRIPTOR_SUFFIX))
          .map(({ name }) => ({ key: name })),
        truncated: !page.list_complete,
        cursor: page.list_complete ? undefined : page.cursor,
      };
    },
  } as unknown as R2Bucket;
}

/**
 * Converts the KV bindings injected by Pages into the R2-shaped bindings the
 * handlers expect. Existing R2 bindings and test doubles are returned as-is.
 */
export function kvStorageEnv<T extends object>(env: T): T {
  const record = env as Record<string, unknown>;
  const converted: Record<string, unknown> = {};
  if (isKvNamespace(record.META)) converted.META = kvBucket(record.META);
  if (isKvNamespace(record.RELEASE_ASSETS)) converted.RELEASE_ASSETS = kvBucket(record.RELEASE_ASSETS);
  return Object.keys(converted).length ? ({ ...record, ...converted } as T) : env;
}
