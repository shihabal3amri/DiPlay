import { latestManifestResponse } from "../../../../../../_shared/latest";
import type { Env } from "../../../../../../_shared/management";
import { json } from "../../../../../../_shared/management";
import {
  SECURITY_PUBLISHED_KEY,
  evaluateSecurity,
  parseSecurityEvidence,
  readSecurityCatalog,
} from "../../../../../../_shared/security-policies";
import { kvStorageEnv } from "../../../../../../_shared/kv-storage";

const SLUG = /^[a-z0-9][a-z0-9-]{0,63}$/;
const ARCH = /^[a-z0-9_-]{1,32}$/;

function first(value: string | string[] | undefined): string | undefined {
  return Array.isArray(value) ? value[0] : value;
}

export const onRequestPost: PagesFunction<Env> = async ({ request, env, params }) => {
  env = kvStorageEnv(env);
  const appId = first(params.appId);
  const platform = first(params.platform);
  const channel = first(params.channel);
  if (!appId || !platform || !channel ||
      !SLUG.test(appId) || !SLUG.test(platform) || !SLUG.test(channel)) {
    return json({ error: "invalid_path" }, 400);
  }
  if (appId !== "diplay" || platform !== "android") {
    return json({ error: "not_found" }, 404);
  }

  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return json({ error: "invalid_request" }, 400);
  }
  const input = body && typeof body === "object" ? body as Record<string, unknown> : {};
  const evidenceInput = input.evidence && typeof input.evidence === "object"
    ? { ...input.evidence as Record<string, unknown>, channel }
    : null;
  const evidence = parseSecurityEvidence(evidenceInput);
  if (!evidence) return json({ error: "invalid_security_evidence" }, 400);

  const arch = input.arch === undefined ? "" : typeof input.arch === "string" ? input.arch.trim() : null;
  if (arch === null || (arch && !ARCH.test(arch))) return json({ error: "invalid_arch" }, 400);

  const catalog = await readSecurityCatalog(env, SECURITY_PUBLISHED_KEY);
  const decision = evaluateSecurity(catalog, evidence);
  if (decision.blocked) {
    return json({
      schemaVersion: 2,
      appId,
      platform,
      channel,
      blocked: true,
      notice: decision.notice,
      update: null,
    });
  }

  const latestUrl = new URL(
    `/api/v1/apps/${encodeURIComponent(appId)}/${encodeURIComponent(platform)}/${encodeURIComponent(channel)}/latest`,
    request.url,
  );
  if (evidence.clientId) latestUrl.searchParams.set("id", evidence.clientId);
  if (arch) latestUrl.searchParams.set("arch", arch);
  const updateResponse = await latestManifestResponse(
    new Request(latestUrl, { method: "GET" }),
    env,
    appId,
    platform,
    channel,
  );
  if (updateResponse.status === 404) {
    return json({
      schemaVersion: 2,
      appId,
      platform,
      channel,
      blocked: false,
      notice: decision.notice,
      update: null,
    });
  }
  if (!updateResponse.ok) return updateResponse;

  return json({
    schemaVersion: 2,
    appId,
    platform,
    channel,
    blocked: false,
    notice: decision.notice,
    update: await updateResponse.json(),
  });
};
