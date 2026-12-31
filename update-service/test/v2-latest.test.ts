import { describe, expect, it } from "vitest";
import { latestManifestResponse } from "../functions/_shared/latest";
import { SECURITY_PUBLISHED_KEY } from "../functions/_shared/security-policies";
import { onRequestPost } from "../functions/api/v2/apps/[appId]/[platform]/[channel]/check";

const LATEST_KEY = "apps/diplay/android/stable/latest.json";
const notice = {
  id: "official-warning",
  title: "检测到非官方版本",
  message: "请从官方网站获取正式版本。",
  severity: "warning",
  display: "ONCE_PER_DAY",
  dismissible: true,
};

const manifest = {
  schemaVersion: 1,
  version: "0.5.6",
  versionName: "0.5.6_凯美瑞A导航适配版",
  versionCode: 5006,
  publishedAt: "2026-12-02T00:00:00.000Z",
  mandatory: false,
  management: { enabled: true, mode: "all", notes: "" },
  artifacts: [{
    name: "DiPlay.apk",
    arch: "universal",
    key: "apps/diplay/android/stable/0.5.6/DiPlay.apk",
    checksumsKey: "apps/diplay/android/stable/0.5.6/SHA256SUMS.txt",
    sha256: "a".repeat(64),
    size: 1024,
  }],
};

function policy(blockUpdates: boolean) {
  return {
    schemaVersion: 1,
    revision: 3,
    updatedAt: "2026-12-02T00:00:00.000Z",
    enabled: true,
    notices: [notice],
    rules: [{
      id: "untrusted-policy",
      name: "非官方构建策略",
      enabled: true,
      priority: 100,
      conditions: { trustStates: ["untrusted"] },
      blockUpdates,
      noticeId: notice.id,
    }],
  };
}

function env(bodies: Record<string, unknown>) {
  return {
    ASSET_BASE_URL: "https://dl.example.com",
    META: {
      get: async (key: string) => bodies[key] === undefined
        ? null
        : { key, json: async () => bodies[key] },
    },
  } as never;
}

function context(bodies: Record<string, unknown>, body: unknown) {
  return {
    request: new Request("https://upd.example.com/api/v2/apps/diplay/android/stable/check", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }),
    env: env(bodies),
    params: { appId: "diplay", platform: "android", channel: "stable" },
  } as never;
}

const requestBody = {
  arch: "universal",
  evidence: {
    clientId: "test-client",
    versionCode: 5006,
    trust: "untrusted",
    reasons: ["certificate_mismatch"],
  },
};

describe("v2 update and security check", () => {
  it("omits all update information when a blocking rule matches", async () => {
    const response = await onRequestPost(context({
      [LATEST_KEY]: manifest,
      [SECURITY_PUBLISHED_KEY]: policy(true),
    }, requestBody));
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body).toMatchObject({
      schemaVersion: 2,
      blocked: true,
      notice,
      update: null,
    });
    expect(JSON.stringify(body)).not.toContain("DiPlay.apk");
    expect(JSON.stringify(body)).not.toContain("https://dl.example.com");
  });

  it("returns the notice and update for a warning-only rule", async () => {
    const response = await onRequestPost(context({
      [LATEST_KEY]: manifest,
      [SECURITY_PUBLISHED_KEY]: policy(false),
    }, requestBody));
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body.blocked).toBe(false);
    expect(body.notice.id).toBe(notice.id);
    expect(body.update.versionCode).toBe(5006);
    expect(body.update.artifacts[0].url).toContain("/DiPlay.apk");
  });

  it("returns the update when no policy is published", async () => {
    const response = await onRequestPost(context({ [LATEST_KEY]: manifest }, requestBody));
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body.blocked).toBe(false);
    expect(body.notice).toBeNull();
    expect(body.update.versionCode).toBe(5006);
  });

  it("reports an empty update instead of exposing a missing-release error as a block", async () => {
    const response = await onRequestPost(context({}, requestBody));
    expect(response.status).toBe(200);
    expect(await response.json()).toMatchObject({
      blocked: false,
      update: null,
    });
  });

  it("rejects malformed evidence", async () => {
    const response = await onRequestPost(context({}, {
      evidence: { trust: "untrusted" },
    }));
    expect(response.status).toBe(400);
    expect(await response.json()).toEqual({ error: "invalid_security_evidence" });
  });

  it("does not apply the DiPlay policy to other apps", async () => {
    const input = context({
      [LATEST_KEY]: manifest,
      [SECURITY_PUBLISHED_KEY]: policy(true),
    }, requestBody) as any;
    input.params = { appId: "installer", platform: "android", channel: "stable" };
    const response = await onRequestPost(input);
    expect(response.status).toBe(404);
    expect(await response.json()).toEqual({ error: "not_found" });
  });

  it("keeps the v1 latest endpoint independent from security policy", async () => {
    const sharedEnv = env({
      [LATEST_KEY]: manifest,
      [SECURITY_PUBLISHED_KEY]: policy(true),
    });
    const response = await latestManifestResponse(
      new Request("https://upd.example.com/api/v1/apps/diplay/android/stable/latest?id=test-client"),
      sharedEnv,
      "diplay",
      "android",
      "stable",
    );
    expect(response.status).toBe(200);
    const body = (await response.json()) as any;
    expect(body.versionCode).toBe(5006);
    expect(body.artifacts).toHaveLength(1);
  });
});
