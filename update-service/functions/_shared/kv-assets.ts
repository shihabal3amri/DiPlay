import {
  KV_ASSET_CHUNK_INFIX,
  KV_ASSET_DESCRIPTOR_SUFFIX,
} from "./kv-storage";

export interface KvAssetDescriptor {
  schemaVersion: 1;
  key: string;
  size: number;
  chunkSize: number;
  chunks: number;
  contentType?: string;
}

export function kvAssetDescriptorKey(key: string): string {
  return `${key}${KV_ASSET_DESCRIPTOR_SUFFIX}`;
}

export function kvAssetChunkKey(key: string, index: number): string {
  return `${key}${KV_ASSET_CHUNK_INFIX}${String(index).padStart(6, "0")}`;
}

function contentTypeFor(key: string): string {
  if (key.toLowerCase().endsWith(".apk")) return "application/vnd.android.package-archive";
  if (key.endsWith(".txt")) return "text/plain; charset=utf-8";
  return "application/octet-stream";
}

function notFound(): Response {
  return new Response("Not Found", {
    status: 404,
    headers: { "content-type": "text/plain; charset=utf-8", "x-content-type-options": "nosniff" },
  });
}

function assetHeaders(key: string, size: number, contentType: string): Record<string, string> {
  return {
    "content-type": contentType,
    "content-length": String(size),
    "cache-control": "public, max-age=31536000, immutable",
    "cdn-cache-control": "public, max-age=31536000, immutable",
    "access-control-allow-origin": "*",
    "x-content-type-options": "nosniff",
  };
}

/**
 * Serves an artifact from the KV store. Large files are split by the publisher
 * into chunks below the 25 MiB KV value limit; smaller files (checksums) are
 * stored directly at their key. Only public artifact keys are reachable: every
 * JSON manifest, snapshot, feedback object and rate-limit counter is refused.
 */
export async function kvAssetResponse(
  kv: KVNamespace | undefined,
  path: string | string[] | undefined,
  method: string,
): Promise<Response> {
  if (method !== "GET" && method !== "HEAD") {
    return new Response("Method Not Allowed", { status: 405, headers: { allow: "GET, HEAD" } });
  }
  if (!kv) return new Response("Storage unavailable", { status: 503 });
  const segments = Array.isArray(path) ? path : path ? path.split("/") : [];
  if (segments.length === 0 || segments.some((part) => !part || part === "." || part === "..")) return notFound();
  const key = `apps/${segments.join("/")}`;
  if (!key.startsWith("apps/") || key.toLowerCase().endsWith(".json")) return notFound();

  const rawDescriptor = await kv.get(kvAssetDescriptorKey(key), "text");
  if (rawDescriptor !== null) {
    let descriptor: KvAssetDescriptor;
    try {
      descriptor = JSON.parse(rawDescriptor) as KvAssetDescriptor;
    } catch {
      return new Response("Invalid asset", { status: 502 });
    }
    if (descriptor.schemaVersion !== 1 || descriptor.key !== key ||
      !Number.isSafeInteger(descriptor.size) || descriptor.size < 0 ||
      !Number.isSafeInteger(descriptor.chunks) || descriptor.chunks < 1) {
      return new Response("Invalid asset", { status: 502 });
    }
    const contentType = descriptor.contentType || contentTypeFor(key);
    const headers = assetHeaders(key, descriptor.size, contentType);
    if (method === "HEAD") return new Response(null, { status: 200, headers });
    let next = 0;
    const body = new ReadableStream<Uint8Array>({
      async pull(controller) {
        if (next >= descriptor.chunks) {
          controller.close();
          return;
        }
        const chunk = await kv.get(kvAssetChunkKey(key, next), "arrayBuffer");
        if (chunk === null) {
          controller.error(new Error("missing asset chunk"));
          return;
        }
        controller.enqueue(new Uint8Array(chunk));
        next += 1;
      },
      cancel() {
        next = descriptor.chunks;
      },
    });
    return new Response(body, { status: 200, headers });
  }

  const raw = await kv.get(key, "arrayBuffer");
  if (raw === null) return notFound();
  const headers = assetHeaders(key, raw.byteLength, contentTypeFor(key));
  if (method === "HEAD") return new Response(null, { status: 200, headers });
  return new Response(raw, { status: 200, headers });
}
