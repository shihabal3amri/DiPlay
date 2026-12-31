import { describe, expect, it } from "vitest";
import {
  isManifest,
  resolveArtifactUrl,
  resolveArtifactUrls,
} from "../functions/_shared/management";
import { buildReleaseIndex } from "../functions/_shared/derived";
import { onRequestGet as latest } from "../functions/api/v1/apps/[appId]/[platform]/[channel]/latest";
import { onRequestGet as publicLatest } from "../functions/api/v1/apps/[appId]/[platform]/[channel]/public-latest";

const BASE = "https://dl.example.com";
const REPO = "sziit-coding/mgulu/diplay-releases";
const CNB_APK = `https://cnb.cool/${REPO}/-/releases/download/v0.7.0/diplay-camry-a-0.7.0.apk`;
const CNB_SUMS = `https://cnb.cool/${REPO}/-/releases/download/v0.7.0/SHA256SUMS.txt`;
const ORIGIN_APK = `${BASE}/apps/diplay/android/stable/0.7.0/0.7.0.apk`;
const ORIGIN_SUMS = `${BASE}/apps/diplay/android/stable/0.7.0/SHA256SUMS.txt`;

const artifact = {
  name: "DiPlay凯美瑞A导航适配版_0.7.0.apk",
  arch: "universal",
  key: "apps/diplay/android/stable/0.7.0/0.7.0.apk",
  checksumsKey: "apps/diplay/android/stable/0.7.0/SHA256SUMS.txt",
  sha256: "a".repeat(64),
  size: 123,
  mirrors: [{
    type: "cnb-release",
    repo: REPO,
    tag: "v0.7.0",
    assetName: "diplay-camry-a-0.7.0.apk",
    url: CNB_APK,
    checksumsUrl: CNB_SUMS,
  }],
};

const manifest = {
  schemaVersion: 1,
  version: "0.7.0",
  versionName: "DiPlay凯美瑞A导航适配版_0.7.0",
  versionCode: 709000,
  publishedAt: "2026-12-28T00:00:00Z",
  mandatory: false,
  management: { enabled: true, mode: "all" as const, notes: "" },
  artifacts: [artifact],
};

const params = { appId: "diplay", platform: "android", channel: "stable" };

function latestContext(extra: Record<string, unknown> = {}) {
  return {
    request: new Request("https://upd.example.com/api/v1/apps/diplay/android/stable/latest?id=test-client"),
    env: {
      ASSET_BASE_URL: BASE,
      META: {
        get: async (key: string) => ({ key, json: async () => manifest }),
      },
      ...extra,
    },
    params,
  } as never;
}

function publicLatestContext(extra: Record<string, unknown> = {}) {
  return {
    request: new Request("https://upd.example.com/api/v1/apps/diplay/android/stable/public-latest"),
    env: {
      ASSET_BASE_URL: BASE,
      META: {
        get: async (key: string) =>
          ({ key, json: async () => manifest }),
        list: async () => ({ objects: [], truncated: false }),
      },
      ...extra,
    },
    params,
  } as never;
}

describe("artifact mirrors", () => {
  it("prefers the CNB mirror and keeps the R2 origin as fallback", () => {
    expect(resolveArtifactUrls(BASE, artifact, "cnb-first")).toEqual({
      url: CNB_APK,
      checksumsUrl: CNB_SUMS,
      fallbackUrl: ORIGIN_APK,
      fallbackChecksumsUrl: ORIGIN_SUMS,
    });
    expect(resolveArtifactUrl(BASE, artifact, undefined)).toEqual({
      url: CNB_APK,
      fallbackUrl: ORIGIN_APK,
    });
  });

  it("serves the origin when mirrors are disabled", () => {
    expect(resolveArtifactUrls(BASE, artifact, "origin-only")).toEqual({
      url: ORIGIN_APK,
      checksumsUrl: ORIGIN_SUMS,
    });
    expect(resolveArtifactUrl(BASE, artifact, "origin-only")).toEqual({ url: ORIGIN_APK });
  });

  it("ignores mirrors that are not plain https CNB release downloads", () => {
    const rejected = [
      "https://evil.example/sziit-coding/mgulu/diplay-releases/-/releases/download/v0.7.0/a.apk",
      "http://cnb.cool/sziit-coding/mgulu/diplay-releases/-/releases/download/v0.7.0/a.apk",
      "https://cnb.cool/other-group/other-repo/-/releases/download/v0.7.0/a.apk",
      "https://cnb.cool/sziit-coding/mgulu/diplay-releases/blob/main/a.apk",
      "https://user@cnb.cool/sziit-coding/mgulu/diplay-releases/-/releases/download/v0.7.0/a.apk",
    ];
    for (const url of rejected) {
      const bad = {
        ...artifact,
        mirrors: [{ type: "cnb-release", repo: REPO, url, checksumsUrl: CNB_SUMS }],
      };
      expect(resolveArtifactUrls(BASE, bad, "cnb-first")).toEqual({
        url: ORIGIN_APK,
        checksumsUrl: ORIGIN_SUMS,
      });
    }
  });

  it("keeps the manifest valid only when mirror entries carry both URLs", () => {
    expect(isManifest(manifest)).toBe(true);
    expect(isManifest({ ...manifest, artifacts: [artifact] })).toBe(true);
    expect(isManifest({
      ...manifest,
      artifacts: [{ ...artifact, mirrors: "not-an-array" }],
    })).toBe(false);
    expect(isManifest({
      ...manifest,
      artifacts: [{ ...artifact, mirrors: [{ type: "cnb-release", url: CNB_APK }] }],
    })).toBe(false);
  });

  it("returns mirror URLs and R2 fallbacks from the update endpoint", async () => {
    const response = await latest(latestContext());
    expect(response.status).toBe(200);
    const body = (await response.json()) as {
      artifacts: Array<{
        url: string;
        checksumsUrl: string;
        fallbackUrl?: string;
        fallbackChecksumsUrl?: string;
      }>;
    };
    expect(body.artifacts[0].url).toBe(CNB_APK);
    expect(body.artifacts[0].checksumsUrl).toBe(CNB_SUMS);
    expect(body.artifacts[0].fallbackUrl).toBe(ORIGIN_APK);
    expect(body.artifacts[0].fallbackChecksumsUrl).toBe(ORIGIN_SUMS);

    const disabled = await latest(latestContext({ ASSET_MIRROR_MODE: "origin-only" }));
    const disabledBody = (await disabled.json()) as {
      artifacts: Array<{ url: string; fallbackUrl?: string }>;
    };
    expect(disabledBody.artifacts[0].url).toBe(ORIGIN_APK);
    expect(disabledBody.artifacts[0].fallbackUrl).toBeUndefined();
  });

  it("returns the mirror from the public download endpoint", async () => {
    const response = await publicLatest(publicLatestContext());
    expect(response.status).toBe(200);
    const body = (await response.json()) as {
      artifacts: Array<{ url: string; fallbackUrl?: string }>;
    };
    expect(body.artifacts[0].url).toBe(CNB_APK);
    expect(body.artifacts[0].fallbackUrl).toBe(ORIGIN_APK);
  });

  it("keeps mirrors in the derived releases index", () => {
    const index = buildReleaseIndex("diplay", "android", "stable", [manifest]);
    expect(index.releases[0].artifacts[0].mirrors).toEqual(artifact.mirrors);
  });
});
