import { describe, expect, it } from "vitest";
import { kvAssetResponse } from "../functions/_shared/kv-assets";
import {
  KV_ASSET_CHUNK_INFIX,
  KV_ASSET_DESCRIPTOR_SUFFIX,
  kvBucket,
  kvStorageEnv,
} from "../functions/_shared/kv-storage";
import { createKvClient } from "../scripts/kv-rest.mjs";

class FakeKv {
  store = new Map<string, Uint8Array>();

  async get(key: string, type?: string): Promise<unknown> {
    const value = this.store.get(key);
    if (!value) return null;
    if (type === "arrayBuffer") {
      return value.buffer.slice(value.byteOffset, value.byteOffset + value.byteLength);
    }
    return new TextDecoder().decode(value);
  }

  async getWithMetadata(key: string, type?: string) {
    return { value: await this.get(key, type), metadata: null, cacheStatus: null };
  }

  async put(key: string, value: unknown): Promise<void> {
    if (typeof value === "string") this.store.set(key, new TextEncoder().encode(value));
    else if (value instanceof ArrayBuffer) this.store.set(key, new Uint8Array(value));
    else if (ArrayBuffer.isView(value)) {
      this.store.set(key, new Uint8Array(value.buffer, value.byteOffset, value.byteLength).slice());
    } else throw new TypeError("unsupported fake KV value");
  }

  async delete(key: string): Promise<void> {
    this.store.delete(key);
  }

  async list({ prefix = "", cursor, limit = 1000 }: {
    prefix?: string;
    cursor?: string;
    limit?: number;
  }) {
    const names = [...this.store.keys()].filter((name) => name.startsWith(prefix)).sort();
    const start = cursor ? Number(cursor) : 0;
    const page = names.slice(start, start + Math.min(limit, 1000));
    const next = start + page.length;
    const complete = next >= names.length;
    return {
      keys: page.map((name) => ({ name })),
      list_complete: complete,
      ...(complete ? {} : { cursor: String(next) }),
    };
  }
}

function fakeKv(): { kv: FakeKv; asBinding: KVNamespace } {
  const kv = new FakeKv();
  return { kv, asBinding: kv as unknown as KVNamespace };
}

function keyOf(segments: string[]) {
  return `apps/${segments.join("/")}`;
}

describe("KV storage adapter", () => {
  it("presents the R2 subset used by the handlers", async () => {
    const { kv, asBinding } = fakeKv();
    const bucket = kvBucket(asBinding);
    await bucket.put("apps/a.json", "{\"ok\":true}");
    const object = await bucket.get("apps/a.json");
    expect(await object!.json()).toEqual({ ok: true });
    expect(await bucket.head("apps/a.json")).not.toBeNull();
    expect(await bucket.head("missing")).toBeNull();
    expect((await bucket.list({ prefix: "apps/" })).objects.map(({ key }) => key))
      .toEqual(["apps/a.json"]);

    kv.store.set("apps/x.apk" + KV_ASSET_DESCRIPTOR_SUFFIX, new TextEncoder().encode(
      JSON.stringify({ schemaVersion: 1, key: "apps/x.apk", size: 2, chunks: 2 }),
    ));
    kv.store.set("apps/x.apk" + KV_ASSET_CHUNK_INFIX + "000000", new Uint8Array([1]));
    kv.store.set("apps/x.apk" + KV_ASSET_CHUNK_INFIX + "000001", new Uint8Array([2]));
    expect((await bucket.list({ prefix: "apps/" })).objects.map(({ key }) => key))
      .not.toContain("apps/x.apk" + KV_ASSET_DESCRIPTOR_SUFFIX);
    await bucket.delete("apps/x.apk");
    expect([...kv.store.keys()]).toEqual(["apps/a.json"]);
  });

  it("converts KV bindings and leaves R2 bindings untouched", () => {
    const { asBinding } = fakeKv();
    const converted = kvStorageEnv({ META: asBinding, RATE_KV: asBinding });
    expect(converted.META).not.toBe(asBinding);
    expect(converted.RATE_KV).toBe(asBinding);

    const r2Like = { get: async () => null };
    const env = { META: r2Like };
    expect(kvStorageEnv(env)).toBe(env);
  });
});

describe("KV asset downloads", () => {
  it("streams chunked files as one response with the original size", async () => {
    const { kv, asBinding } = fakeKv();
    const segments = ["diplay", "android", "stable", "1.0.0", "app.apk"];
    const key = keyOf(segments);
    const first = new Uint8Array([1, 2, 3]);
    const second = new Uint8Array([4, 5]);
    await kv.put(key + KV_ASSET_DESCRIPTOR_SUFFIX, JSON.stringify({
      schemaVersion: 1,
      key,
      size: 5,
      chunkSize: 3,
      chunks: 2,
      contentType: "application/vnd.android.package-archive",
    }));
    await kv.put(key + KV_ASSET_CHUNK_INFIX + "000000", first);
    await kv.put(key + KV_ASSET_CHUNK_INFIX + "000001", second);

    const response = await kvAssetResponse(asBinding, segments, "GET");
    expect(response.status).toBe(200);
    expect(response.headers.get("content-length")).toBe("5");
    expect(response.headers.get("content-type")).toBe("application/vnd.android.package-archive");
    expect(response.headers.get("cache-control")).toContain("immutable");
    expect(new Uint8Array(await response.arrayBuffer())).toEqual(new Uint8Array([1, 2, 3, 4, 5]));

    const head = await kvAssetResponse(asBinding, segments, "HEAD");
    expect(head.status).toBe(200);
    expect(head.headers.get("content-length")).toBe("5");
    expect(await head.text()).toBe("");
  });

  it("serves small checksum files directly and hides JSON manifests", async () => {
    const { kv, asBinding } = fakeKv();
    const segments = ["diplay", "android", "stable", "1.0.0", "SHA256SUMS.txt"];
    await kv.put(keyOf(segments), "abc  app.apk\n");
    const response = await kvAssetResponse(asBinding, segments, "GET");
    expect(response.status).toBe(200);
    expect(await response.text()).toBe("abc  app.apk\n");
    expect(response.headers.get("content-type")).toContain("text/plain");

    await kv.put("apps/diplay/android/stable/latest.json", "{\"secret\":true}");
    const blocked = await kvAssetResponse(
      asBinding,
      ["diplay", "android", "stable", "latest.json"],
      "GET",
    );
    expect(blocked.status).toBe(404);
    expect((await kvAssetResponse(asBinding, ["missing", "app.apk"], "GET")).status).toBe(404);
  });
});

describe("KV REST publisher client", () => {
  function fakeFetchFor(store: Map<string, Uint8Array>): typeof fetch {
    const marker = "/values/";
    return (async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(String(input));
      const method = (init?.method ?? "GET").toUpperCase();
      if (url.pathname.endsWith("/keys")) {
        const prefix = url.searchParams.get("prefix") ?? "";
        const names = [...store.keys()].filter((name) => name.startsWith(prefix)).sort();
        return new Response(JSON.stringify({
          success: true,
          result: names.map((name) => ({ name })),
          result_info: { cursor: "" },
        }), { status: 200, headers: { "content-type": "application/json" } });
      }
      const index = url.pathname.indexOf(marker);
      if (index < 0) return new Response("not found", { status: 404 });
      const key = decodeURIComponent(url.pathname.slice(index + marker.length));
      if (method === "PUT") {
        const body = init?.body;
        const bytes = typeof body === "string"
          ? new TextEncoder().encode(body)
          : body instanceof ArrayBuffer
            ? new Uint8Array(body)
            : new Uint8Array((body as ArrayBufferView).buffer,
              (body as ArrayBufferView).byteOffset, (body as ArrayBufferView).byteLength);
        store.set(key, bytes.slice());
        return new Response("", { status: 200 });
      }
      if (method === "DELETE") {
        store.delete(key);
        return new Response("", { status: 200 });
      }
      const value = store.get(key);
      if (!value) return new Response("not found", { status: 404 });
      return new Response(value.buffer.slice(value.byteOffset, value.byteOffset + value.byteLength) as ArrayBuffer, {
        status: 200,
      });
    }) as typeof fetch;
  }

  it("chunks an APK above 25 MiB and serves it back through the Function route", async () => {
    const store = new Map<string, Uint8Array>();
    const client = createKvClient({
      accountId: "account",
      namespaceId: "namespace",
      token: "token",
      fetchImpl: fakeFetchFor(store),
      chunkBytes: 5,
      maxValueBytes: 10,
    });
    const segments = ["diplay", "android", "stable", "1.0.0", "app.apk"];
    const key = keyOf(segments);
    const bytes = new Uint8Array(11).fill(7);
    await client.putValue(key, bytes, "application/vnd.android.package-archive");

    expect(store.has(key)).toBe(false);
    expect(store.has(key + KV_ASSET_DESCRIPTOR_SUFFIX)).toBe(true);
    expect(store.has(key + KV_ASSET_CHUNK_INFIX + "000000")).toBe(true);
    expect(store.has(key + KV_ASSET_CHUNK_INFIX + "000001")).toBe(true);
    expect(store.has(key + KV_ASSET_CHUNK_INFIX + "000002")).toBe(true);
    expect(await client.listAll("apps/")).toEqual([]);
    expect(new Uint8Array(await client.getValue(key))).toEqual(bytes);

    const fake = new FakeKv();
    fake.store = store;
    const response = await kvAssetResponse(fake as unknown as KVNamespace, segments, "GET");
    expect(response.status).toBe(200);
    expect(response.headers.get("content-length")).toBe(String(bytes.byteLength));
    expect(new Uint8Array(await response.arrayBuffer())).toEqual(new Uint8Array(bytes));

    await client.putValue("apps/diplay/android/stable/latest.json",
      new TextEncoder().encode("{\"ok\":1}"), "application/json");
    expect(await client.listAll("apps/")).toEqual(["apps/diplay/android/stable/latest.json"]);
  });
});
