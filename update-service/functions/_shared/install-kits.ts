import {
  json,
  resolveArtifactUrl,
  type StoredManifest,
} from "./management";
import { openReleaseFor } from "./derived";

export interface InstallKitEnv {
  META: R2Bucket;
  ASSET_BASE_URL: string;
  ASSET_MIRROR_MODE?: string;
}

export interface KitFile {
  name: string;
  downloadUrl: string;
  sizeBytes: number;
  sha256: string;
}

export interface KitPostInstall {
  type: string;
  op: string;
  mode: string;
}

export interface KitApp {
  id: string;
  label: string;
  replaces: string;
  packageName: string;
  versionName: string;
  versionCode: number;
  required: boolean;
  order: number;
  installMode: string;
  backupDefault: boolean;
  minSdk: number;
  abis: string[];
  notes?: string;
  files: KitFile[];
  postInstall: KitPostInstall[];
}

export interface DeviceProfile {
  id: string;
  name: string;
  match: {
    modelRegex?: string;
    fingerprintRegex?: string;
    sdkRange?: [number, number];
  };
}

export interface InstallKitResponse {
  schemaVersion: number;
  kitId: string;
  channel: string;
  kitVersion: string;
  publishedAt?: string;
  minToolVersion: number;
  uninstallNotice?: string;
  deviceProfiles: DeviceProfile[];
  apps: KitApp[];
}

// The DiPlay entry is resolved at request time from the app update interface.
// Everything else is authored here and mirrors the validated mock data.
interface DiplayAppTemplate {
  id: string;
  label: string;
  replaces: string;
  packageName: string;
  required: boolean;
  order: number;
  installMode: string;
  backupDefault: boolean;
  minSdk: number;
  abis: string[];
  notes: string;
  postInstall: KitPostInstall[];
  source: { appId: string; platform: string };
}

interface KitConfig {
  kitId: string;
  channel: string;
  minToolVersion: number;
  uninstallNotice: string;
  deviceProfiles: DeviceProfile[];
  diplay: DiplayAppTemplate;
}

const KIT_CHANNELS = ["stable", "beta"] as const;

const CAMRY_A: KitConfig = {
  kitId: "camry-a",
  channel: "stable",
  minToolVersion: 1,
  uninstallNotice:
    "卸载丰云悦享不会影响车联网功能（包括里程、油耗数据显示、远程空调等），这些功能由车机系统提供。",
  deviceProfiles: [
    {
      id: "camry-a-pioneer",
      name: "凯美瑞 A 导航",
      match: {
        modelRegex: ".*(Camry|A导航).*",
        fingerprintRegex: ".*camry.*",
        sdkRange: [24, 25],
      },
    },
  ],
  diplay: {
    id: "diplay",
    label: "DiPlay",
    replaces: "丰云悦享",
    packageName: "com.gtmc.app.fengyunyx.b819",
    required: true,
    order: 1,
    installMode: "auto",
    backupDefault: true,
    minSdk: 23,
    abis: ["armeabi-v7a"],
    notes: "DiPlay 凯美瑞 A 导航适配版",
    postInstall: [{ type: "appops", op: "ACTIVATE_VPN", mode: "allow" }],
    source: { appId: "diplay", platform: "android" },
  },
};

const KITS: Record<string, KitConfig> = {
  [CAMRY_A.kitId]: CAMRY_A,
};

function pickArtifact(manifest: StoredManifest) {
  const apks = manifest.artifacts.filter((artifact) => artifact.name.endsWith(".apk"));
  return apks.find((artifact) => artifact.arch === "universal") ??
    apks.find((artifact) => artifact.arch === "armeabi-v7a") ??
    apks.find((artifact) => !artifact.arch) ?? null;
}

async function latestDiplayManifest(
  env: InstallKitEnv,
  appId: string,
  platform: string,
): Promise<{ channel: string; manifest: StoredManifest } | null> {
  // The installer follows the same rule as the download page: a release in a
  // whitelist or partial rollout is not public, so it serves the newest full one.
  const loaded: Array<{ channel: string; manifest: StoredManifest | null }> = await Promise.all(
    KIT_CHANNELS.map(async (channel) => ({
      channel,
      manifest: await openReleaseFor(env.META, appId, platform, channel),
    })),
  );
  const candidates = loaded.filter(
    (item): item is { channel: string; manifest: StoredManifest } => item.manifest !== null,
  );
  if (candidates.length === 0) return null;
  candidates.sort((left, right) => {
    if (left.manifest.versionCode !== right.manifest.versionCode) {
      return right.manifest.versionCode - left.manifest.versionCode;
    }
    return left.channel === "stable" ? -1 : 1;
  });
  return candidates[0];
}

async function buildDiplayApp(
  env: InstallKitEnv,
  template: DiplayAppTemplate,
): Promise<{ app: KitApp; publishedAt?: string } | { error: Response }> {
  const base = env.ASSET_BASE_URL?.trim();
  if (!base) return { error: json({ error: "asset_base_url_not_configured" }, 500) };

  const latest = await latestDiplayManifest(env, template.source.appId, template.source.platform);
  if (!latest) return { error: json({ error: "diplay_release_unavailable" }, 503) };

  const artifact = pickArtifact(latest.manifest);
  if (!artifact) return { error: json({ error: "diplay_artifact_not_found" }, 503) };

  if (!artifact.size || !Number.isSafeInteger(artifact.size) || artifact.size < 1 ||
      !artifact.sha256 || !/^[a-f0-9]{64}$/i.test(artifact.sha256)) {
    return { error: json({ error: "invalid_manifest" }, 502) };
  }
  const resolved = resolveArtifactUrl(base, artifact, env.ASSET_MIRROR_MODE);
  const downloadUrl = resolved.url;
  if (!downloadUrl) return { error: json({ error: "invalid_manifest" }, 502) };

  const app: KitApp = {
    id: template.id,
    label: template.label,
    replaces: template.replaces,
    packageName: template.packageName,
    versionName: latest.manifest.versionName ?? latest.manifest.version,
    versionCode: latest.manifest.versionCode,
    required: template.required,
    order: template.order,
    installMode: template.installMode,
    backupDefault: template.backupDefault,
    minSdk: template.minSdk,
    abis: template.abis,
    notes: template.notes,
    files: [
      {
        name: artifact.name,
        downloadUrl,
        sizeBytes: artifact.size,
        sha256: artifact.sha256,
      },
    ],
    postInstall: template.postInstall,
  };
  return { app, publishedAt: latest.manifest.publishedAt };
}

export async function buildInstallKitResponse(
  env: InstallKitEnv,
  kitId: string | undefined,
  channel: string | undefined,
): Promise<Response> {
  const config = kitId ? KITS[kitId] : undefined;
  if (!config) return json({ error: "not_found" }, 404);
  if (channel && channel !== config.channel) return json({ error: "not_found" }, 404);

  const diplay = await buildDiplayApp(env, config.diplay);
  if ("error" in diplay) return diplay.error;

  const body: InstallKitResponse = {
    schemaVersion: 1,
    kitId: config.kitId,
    channel: config.channel,
    kitVersion: String(diplay.app.versionCode),
    ...(diplay.publishedAt ? { publishedAt: diplay.publishedAt } : {}),
    minToolVersion: config.minToolVersion,
    uninstallNotice: config.uninstallNotice,
    deviceProfiles: config.deviceProfiles,
    apps: [diplay.app],
  };
  return json(body, 200, { cacheTtl: 60 });
}
