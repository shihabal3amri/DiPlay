import { describe, expect, it } from "vitest";
import { SECURITY_PUBLISHED_KEY } from "../functions/_shared/security-policies";
import { onRequestPost } from "../functions/api/v1/apps/[appId]/[platform]/security/check";

const notice = {
  id: "official-warning",
  title: "检测到非官方版本",
  message: "请从官方网站获取正式版本。",
  severity: "warning",
  display: "ONCE_PER_DAY",
  dismissible: true,
};

const policy = {
  schemaVersion: 1,
  revision: 7,
  updatedAt: "2026-12-02T00:00:00.000Z",
  enabled: true,
  notices: [notice],
  rules: [{
    id: "internal-rule-name",
    name: "服务端内部规则",
    enabled: true,
    priority: 100,
    conditions: { trustStates: ["untrusted"] },
    blockUpdates: true,
    noticeId: notice.id,
  }],
};

function context(body: unknown, withPolicy = true) {
  return {
    request: new Request("https://upd.example.com/api/v1/apps/diplay/android/security/check", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }),
    env: {
      META: {
        get: async (key: string) => withPolicy && key === SECURITY_PUBLISHED_KEY
          ? { key, json: async () => policy }
          : null,
      },
    },
    params: { appId: "diplay", platform: "android" },
  } as never;
}

const evidence = {
  clientId: "test-client",
  channel: "beta",
  versionCode: 5006,
  trust: "untrusted",
  reasons: ["certificate_mismatch"],
};

describe("public security check", () => {
  it("returns only the public decision and notice", async () => {
    const response = await onRequestPost(context(evidence));
    expect(response.status).toBe(200);
    expect(await response.json()).toEqual({
      blocked: true,
      notice,
    });
  });

  it("allows clients when no published policy exists", async () => {
    const response = await onRequestPost(context(evidence, false));
    expect(response.status).toBe(200);
    expect(await response.json()).toEqual({
      blocked: false,
      notice: null,
    });
  });

  it("rejects non-DiPlay paths", async () => {
    const input = context(evidence) as any;
    input.params = { appId: "other", platform: "android" };
    const response = await onRequestPost(input);
    expect(response.status).toBe(404);
  });
});
