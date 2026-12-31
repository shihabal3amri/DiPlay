import type { Env } from "../../../../../../_shared/management";
import { json } from "../../../../../../_shared/management";
import {
  SECURITY_PUBLISHED_KEY,
  evaluateSecurity,
  parseSecurityEvidence,
  readSecurityCatalog,
} from "../../../../../../_shared/security-policies";
import { kvStorageEnv } from "../../../../../../_shared/kv-storage";

const SEGMENT = /^[a-z0-9][a-z0-9-]{0,63}$/;

export const onRequestPost: PagesFunction<Env> = async ({ request, env, params }) => {
  env = kvStorageEnv(env);
  const appId = String(params.appId ?? "");
  const platform = String(params.platform ?? "");
  if (appId !== "diplay" || platform !== "android" || !SEGMENT.test(appId) || !SEGMENT.test(platform)) {
    return json({ error: "not_found" }, 404);
  }
  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return json({ error: "invalid_request" }, 400);
  }
  const evidence = parseSecurityEvidence(body);
  if (!evidence) return json({ error: "invalid_security_evidence" }, 400);
  const catalog = await readSecurityCatalog(env, SECURITY_PUBLISHED_KEY);
  const decision = evaluateSecurity(catalog, evidence);
  return json({
    blocked: decision.blocked,
    notice: decision.notice,
  }, 200, { cors: true });
};
