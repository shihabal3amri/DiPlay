import { isAdmin } from "../../../../_shared/admin-auth";
import type { Env } from "../../../../_shared/management";
import { json } from "../../../../_shared/management";
import { kvStorageEnv } from "../../../../_shared/kv-storage";
import {
  SECURITY_DRAFT_KEY,
  SECURITY_PUBLISHED_KEY,
  evaluateSecurity,
  parseSecurityEvidence,
  readSecurityCatalog,
} from "../../../../_shared/security-policies";

export const onRequestPost: PagesFunction<Env> = async ({ request, env }) => {
  env = kvStorageEnv(env);
  if (!await isAdmin(request, env)) return json({ error: "unauthorized" }, 401, { cors: false });
  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return json({ error: "invalid_request" }, 400, { cors: false });
  }
  const input = body && typeof body === "object" ? body as Record<string, unknown> : {};
  const evidence = parseSecurityEvidence(input.evidence);
  if (!evidence) return json({ error: "invalid_security_evidence" }, 400, { cors: false });
  const source = input.source === "published" ? SECURITY_PUBLISHED_KEY : SECURITY_DRAFT_KEY;
  const catalog = await readSecurityCatalog(env, source);
  const decision = evaluateSecurity(catalog, evidence);
  return json({
    blocked: decision.blocked,
    notice: decision.notice,
    matchedRule: decision.matchedRule ? {
      id: decision.matchedRule.id,
      name: decision.matchedRule.name,
      priority: decision.matchedRule.priority,
    } : null,
    catalogRevision: catalog?.revision ?? 0,
    catalogEnabled: catalog?.enabled ?? false,
  }, 200, { cors: false });
};
