import { describe, expect, it } from "vitest";
import { createSession, sessionCookieName } from "../functions/_shared/admin-auth";
import {
  SECURITY_DRAFT_KEY,
  SECURITY_PUBLISHED_KEY,
} from "../functions/_shared/security-policies";
import {
  onRequestGet,
  onRequestPost,
  onRequestPut,
} from "../functions/api/v1/admin/security";
import { onRequestPost as preview } from "../functions/api/v1/admin/security/preview";

const ADMIN_SECRET = "test-session-secret";
const ADMIN_USERNAME = "admin";
const BASE_URL = "https://upd.example.com/api/v1/admin/security";

const notice = {
  id: "official-warning",
  title: "检测到非官方版本",
  message: "请从官方网站获取正式版本。",
  severity: "warning",
  display: "ONCE_PER_DAY",
  dismissible: true,
};

function catalog(enabled = true, revision = 1) {
  return {
    schemaVersion: 1,
    revision,
    updatedAt: "2026-12-02T00:00:00.000Z",
    enabled,
    notices: [notice],
    rules: [{
      id: "block-untrusted",
      name: "阻断非官方构建",
      enabled: true,
      priority: 100,
      conditions: { trustStates: ["untrusted"] },
      blockUpdates: true,
      noticeId: notice.id,
    }],
  };
}

function memoryBucket(initial: Record<string, unknown> = {}) {
  const store = new Map(Object.entries(initial).map(([key, value]) => [key, JSON.stringify(value)]));
  return {
    store,
    get: async (key: string) => store.has(key)
      ? { key, json: async () => JSON.parse(store.get(key)!) }
      : null,
    put: async (key: string, body: string) => { store.set(key, body); },
  };
}

async function context(bucket: ReturnType<typeof memoryBucket>) {
  const env = {
    META: bucket as never,
    ADMIN_USERNAME,
    ADMIN_PASSWORD_HASH: "unused",
    ADMIN_SESSION_SECRET: ADMIN_SECRET,
  };
  const token = await createSession(env as never);
  return {
    env: env as never,
    headers: { cookie: `${sessionCookieName}=${token}`, "content-type": "application/json" },
  };
}

function call(handler: typeof onRequestPut, env: never, headers: Record<string, string>, body?: unknown) {
  const init: RequestInit = { method: "GET", headers };
  if (body !== undefined) {
    init.method = "PUT";
    init.body = JSON.stringify(body);
  }
  return handler({ request: new Request(BASE_URL, init), env, params: {} } as never);
}

function post(env: never, headers: Record<string, string>, body: unknown) {
  return onRequestPost({
    request: new Request(BASE_URL, {
      method: "POST",
      headers,
      body: JSON.stringify(body),
    }),
    env,
    params: {},
  } as never);
}

function previewCall(env: never, headers: Record<string, string>, body: unknown) {
  return preview({
    request: new Request(`${BASE_URL}/preview`, {
      method: "POST",
      headers,
      body: JSON.stringify(body),
    }),
    env,
    params: {},
  } as never);
}

function stored(bucket: ReturnType<typeof memoryBucket>, key: string) {
  return JSON.parse(bucket.store.get(key)!);
}

describe("admin security management", () => {
  it("requires an administrator session", async () => {
    const bucket = memoryBucket();
    const { env } = await context(bucket);
    const response = await onRequestGet({
      request: new Request(BASE_URL),
      env,
      params: {},
    } as never);
    expect(response.status).toBe(401);
  });

  it("saves a draft without changing the published catalog", async () => {
    const published = catalog(true, 9);
    const bucket = memoryBucket({ [SECURITY_PUBLISHED_KEY]: published });
    const { env, headers } = await context(bucket);

    const response = await call(onRequestPut, env, headers, {
      enabled: true,
      notices: [notice],
      rules: [{
        ...published.rules[0],
        blockUpdates: false,
      }],
    });
    expect(response.status).toBe(200);
    expect(stored(bucket, SECURITY_DRAFT_KEY).rules[0].blockUpdates).toBe(false);
    expect(stored(bucket, SECURITY_PUBLISHED_KEY)).toEqual(published);
  });

  it("publishes the saved draft and records an immutable revision", async () => {
    const bucket = memoryBucket({ [SECURITY_DRAFT_KEY]: catalog(true, 4) });
    const { env, headers } = await context(bucket);

    const response = await post(env, headers, { action: "publish" });
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body.published.enabled).toBe(true);
    expect(body.published.revision).toBe(5);
    expect(stored(bucket, SECURITY_PUBLISHED_KEY).revision).toBe(5);
    expect(stored(bucket, "apps/diplay/android/security/history/00000005.json").revision).toBe(5);
  });

  it("preserves a disabled draft when publishing", async () => {
    const bucket = memoryBucket({ [SECURITY_DRAFT_KEY]: catalog(false, 1) });
    const { env, headers } = await context(bucket);

    const response = await post(env, headers, { action: "publish" });
    expect(response.status).toBe(200);
    expect(((await response.json()) as any).published.enabled).toBe(false);
  });

  it("disables the live policy and records the revision", async () => {
    const bucket = memoryBucket({ [SECURITY_PUBLISHED_KEY]: catalog(true, 11) });
    const { env, headers } = await context(bucket);

    const response = await post(env, headers, { action: "disable" });
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body.published.enabled).toBe(false);
    expect(body.published.revision).toBe(12);
    expect(stored(bucket, "apps/diplay/android/security/history/00000012.json").enabled).toBe(false);
  });

  it("previews internal rule matches for administrators", async () => {
    const bucket = memoryBucket({ [SECURITY_DRAFT_KEY]: catalog(true, 1) });
    const { env, headers } = await context(bucket);

    const response = await previewCall(env, headers, {
      source: "draft",
      evidence: {
        clientId: "test-client",
        channel: "beta",
        versionCode: 5006,
        trust: "untrusted",
        reasons: ["certificate_mismatch"],
      },
    });
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body.blocked).toBe(true);
    expect(body.matchedRule).toMatchObject({
      id: "block-untrusted",
      name: "阻断非官方构建",
      priority: 100,
    });
  });
});
