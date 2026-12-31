import { isAdmin } from "../../../_shared/admin-auth";
import type { Env } from "../../../_shared/management";
import { json } from "../../../_shared/management";
import { kvStorageEnv } from "../../../_shared/kv-storage";
import {
  SECURITY_DRAFT_KEY,
  SECURITY_PUBLISHED_KEY,
  disableSecurityCatalog,
  emptySecurityCatalog,
  parseSecurityCatalog,
  publishSecurityCatalog,
  readSecurityCatalog,
  writeSecurityCatalog,
} from "../../../_shared/security-policies";

export const onRequestGet: PagesFunction<Env> = async ({ request, env }) => {
  env = kvStorageEnv(env);
  if (!await isAdmin(request, env)) return json({ error: "unauthorized" }, 401, { cors: false });
  const [draft, published] = await Promise.all([
    readSecurityCatalog(env, SECURITY_DRAFT_KEY),
    readSecurityCatalog(env, SECURITY_PUBLISHED_KEY),
  ]);
  return json({
    draft: draft ?? published ?? emptySecurityCatalog(),
    published,
  }, 200, { cors: false });
};

export const onRequestPut: PagesFunction<Env> = async ({ request, env }) => {
  env = kvStorageEnv(env);
  if (!await isAdmin(request, env)) return json({ error: "unauthorized" }, 401, { cors: false });
  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return json({ error: "invalid_request" }, 400, { cors: false });
  }
  const [draft, published] = await Promise.all([
    readSecurityCatalog(env, SECURITY_DRAFT_KEY),
    readSecurityCatalog(env, SECURITY_PUBLISHED_KEY),
  ]);
  const revision = Math.max(draft?.revision ?? 0, published?.revision ?? 0) + 1;
  const catalog = parseSecurityCatalog(body, revision, undefined, env.UPDATE_API_BASE);
  if (!catalog) return json({ error: "invalid_security_catalog" }, 400, { cors: false });
  await writeSecurityCatalog(env.META, SECURITY_DRAFT_KEY, catalog);
  return json({ ok: true, draft: catalog }, 200, { cors: false });
};

export const onRequestPost: PagesFunction<Env> = async ({ request, env }) => {
  env = kvStorageEnv(env);
  if (!await isAdmin(request, env)) return json({ error: "unauthorized" }, 401, { cors: false });
  let body: unknown;
  try {
    body = await request.json();
  } catch {
    return json({ error: "invalid_request" }, 400, { cors: false });
  }
  const action = body && typeof body === "object" ? (body as Record<string, unknown>).action : null;
  if (action === "publish") {
    const draft = await readSecurityCatalog(env, SECURITY_DRAFT_KEY);
    if (!draft) return json({ error: "draft_not_found" }, 404, { cors: false });
    return json({ ok: true, published: await publishSecurityCatalog(env, draft) }, 200, { cors: false });
  }
  if (action === "disable") {
    const disabled = await disableSecurityCatalog(env);
    if (!disabled) return json({ error: "published_catalog_not_found" }, 404, { cors: false });
    return json({ ok: true, published: disabled }, 200, { cors: false });
  }
  return json({ error: "invalid_action" }, 400, { cors: false });
};
