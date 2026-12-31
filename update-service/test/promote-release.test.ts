import { describe, expect, it } from "vitest";
import { GetObjectCommand, ListObjectsV2Command, PutObjectCommand } from "@aws-sdk/client-s3";
import { promoteRelease } from "../scripts/promote-release.mjs";

function manifest(versionName: string, versionCode: number) {
  return {
    schemaVersion: 1,
    version: versionName,
    versionName,
    versionCode,
    publishedAt: "2026-12-28T00:00:00Z",
    management: { enabled: false, mode: "all", notes: "" },
    artifacts: [{
      name: `${versionName}.apk`,
      arch: "universal",
      key: `apps/diplay/android/alpha/${versionName}/${versionName}.apk`,
      checksumsKey: `apps/diplay/android/alpha/${versionName}/SHA256SUMS.txt`,
      sha256: "a".repeat(64),
      size: 10,
    }],
  };
}

class FakeBucket {
  objects = new Map<string, string>();

  async send(command: unknown) {
    if (command instanceof GetObjectCommand) {
      const body = this.objects.get(command.input.Key ?? "");
      if (body === undefined) {
        const missing = new Error("NoSuchKey");
        missing.name = "NoSuchKey";
        throw missing;
      }
      return { Body: { transformToString: async () => body } };
    }
    if (command instanceof PutObjectCommand) {
      const key = command.input.Key ?? "";
      this.objects.set(key, String(command.input.Body));
      return {};
    }
    if (command instanceof ListObjectsV2Command) {
      const prefix = command.input.Prefix ?? "";
      const Contents = [...this.objects.keys()]
        .filter((key) => key.startsWith(prefix))
        .sort()
        .map((Key) => ({ Key }));
      return { Contents, IsTruncated: false };
    }
    throw new Error("unexpected command");
  }

  json(key: string) {
    const body = this.objects.get(key);
    return body ? JSON.parse(body) : null;
  }
}

describe("promoteRelease", () => {
  it("marks the target current, demotes the previous snapshot and rebuilds derived objects", async () => {
    const bucket = new FakeBucket();
    const prefix = "apps/diplay/android/alpha";
    const first = manifest("0.6.7-alpha.01", 6070001);
    const second = manifest("0.6.7-alpha.02", 6070002);
    bucket.objects.set(`${prefix}/releases/0.6.7-alpha.01.json`, `${JSON.stringify(first)}\n`);
    bucket.objects.set(`${prefix}/releases/0.6.7-alpha.02.json`, `${JSON.stringify(second)}\n`);
    bucket.objects.set(`${prefix}/latest.json`, JSON.stringify({
      ...first,
      management: { enabled: true, published: true, mode: "all", notes: "" },
    }));

    const result = await promoteRelease({
      client: bucket,
      metaBucket: "meta",
      appId: "diplay",
      platform: "android",
      channel: "alpha",
      releaseKey: "0.6.7-alpha.02",
    });

    expect(result).toEqual({ releaseKey: "0.6.7-alpha.02", previousReleaseKey: "0.6.7-alpha.01" });
    const latest = bucket.json(`${prefix}/latest.json`);
    expect(latest.versionName).toBe("0.6.7-alpha.02");
    expect(latest.management.enabled).toBe(true);
    expect(latest.management.published).toBe(true);
    expect(bucket.json(`${prefix}/releases/0.6.7-alpha.02.json`).management.enabled).toBe(true);
    expect(bucket.json(`${prefix}/releases/0.6.7-alpha.01.json`).management.enabled).toBe(false);
    expect(bucket.objects.has(`${prefix}/releases-index.json`)).toBe(true);
    expect(bucket.objects.has(`${prefix}/latest-all.json`)).toBe(true);
    expect(bucket.objects.has("apps/diplay/android/latest-any.json")).toBe(true);
  });

  it("fails when the release snapshot does not exist", async () => {
    const bucket = new FakeBucket();
    await expect(promoteRelease({
      client: bucket,
      metaBucket: "meta",
      appId: "diplay",
      platform: "android",
      channel: "alpha",
      releaseKey: "0.6.7-alpha.09",
    })).rejects.toThrow("release snapshot not found");
  });
});
