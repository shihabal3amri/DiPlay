import type { Env } from "./management";
import { putJson } from "./management";

export const SECURITY_SCHEMA_VERSION = 1;
export const SECURITY_DRAFT_KEY = "apps/diplay/android/security/draft.json";
export const SECURITY_PUBLISHED_KEY = "apps/diplay/android/security/published.json";

export type SecurityChannel = "stable" | "beta" | "alpha";
export type SecurityTrustState = "official" | "unknown" | "untrusted";
export type SecuritySeverity = "info" | "warning" | "critical";
export type SecurityDisplay = "ALWAYS" | "ONCE" | "ONCE_PER_DAY" | "ONCE_PER_VERSION";

export interface SecurityAction {
  label: string;
  url: string;
}

export interface SecurityNotice {
  id: string;
  title: string;
  message: string;
  severity: SecuritySeverity;
  display: SecurityDisplay;
  dismissible: boolean;
  action?: SecurityAction;
}

export interface SecurityConditions {
  trustStates?: SecurityTrustState[];
  reasons?: string[];
  channels?: SecurityChannel[];
  minVersionCode?: number;
  maxVersionCode?: number;
  clientIds?: string[];
}

export interface SecurityRule {
  id: string;
  name: string;
  enabled: boolean;
  priority: number;
  conditions: SecurityConditions;
  blockUpdates: boolean;
  noticeId?: string;
}

export interface SecurityCatalog {
  schemaVersion: number;
  revision: number;
  updatedAt: string;
  enabled: boolean;
  notices: SecurityNotice[];
  rules: SecurityRule[];
}

export interface SecurityEvidence {
  clientId?: string;
  channel: SecurityChannel;
  versionCode: number;
  trust: SecurityTrustState;
  reasons: string[];
}

export interface SecurityDecision {
  blocked: boolean;
  notice: SecurityNotice | null;
  matchedRule: SecurityRule | null;
}

const ID = /^[a-z0-9][a-z0-9-]{0,63}$/;
const CLIENT_ID = /^[A-Za-z0-9_-]{1,64}$/;
const REASON = /^[a-z0-9][a-z0-9_:-]{0,63}$/;
const TRUST_STATES = new Set<SecurityTrustState>(["official", "unknown", "untrusted"]);
const CHANNELS = new Set<SecurityChannel>(["stable", "beta", "alpha"]);
const SEVERITIES = new Set<SecuritySeverity>(["info", "warning", "critical"]);
const DISPLAYS = new Set<SecurityDisplay>(["ALWAYS", "ONCE", "ONCE_PER_DAY", "ONCE_PER_VERSION"]);

export function emptySecurityCatalog(now = new Date().toISOString()): SecurityCatalog {
  return {
    schemaVersion: SECURITY_SCHEMA_VERSION,
    revision: 0,
    updatedAt: now,
    enabled: false,
    notices: [],
    rules: [],
  };
}

function boundedString(value: unknown, maximum: number): string | null {
  return typeof value === "string" && value.trim().length > 0 && value.length <= maximum
    ? value.trim()
    : null;
}

function uniqueStrings(value: unknown, maximum: number, pattern: RegExp): string[] | null {
  if (!Array.isArray(value) || value.length > maximum) return null;
  if (value.some((item) => typeof item !== "string" || !pattern.test(item))) return null;
  return [...new Set(value as string[])];
}

function validNoticeUrl(value: string, origin?: string): boolean {
  try {
    const url = new URL(value);
    return url.protocol === "https:" &&
      !url.username &&
      !url.password &&
      url.origin === origin;
  } catch {
    return false;
  }
}

function parseNotice(value: unknown, origin?: string): SecurityNotice | null {
  if (!value || typeof value !== "object") return null;
  const input = value as Record<string, unknown>;
  const id = typeof input.id === "string" && ID.test(input.id) ? input.id : null;
  const title = boundedString(input.title, 200);
  const message = boundedString(input.message, 4000);
  const severity = input.severity as SecuritySeverity;
  const display = input.display as SecurityDisplay;
  if (!id || !title || !message || !SEVERITIES.has(severity) || !DISPLAYS.has(display)) return null;
  if (typeof input.dismissible !== "boolean") return null;
  let action: SecurityAction | undefined;
  if (input.action !== undefined) {
    if (!input.action || typeof input.action !== "object") return null;
    const raw = input.action as Record<string, unknown>;
    const label = boundedString(raw.label, 80);
    const url = boundedString(raw.url, 500);
    if (!label || !url || !validNoticeUrl(url, origin)) return null;
    action = { label, url };
  }
  return { id, title, message, severity, display, dismissible: input.dismissible, ...(action ? { action } : {}) };
}

function parseConditions(value: unknown): SecurityConditions | null {
  if (!value || typeof value !== "object") return null;
  const input = value as Record<string, unknown>;
  const conditions: SecurityConditions = {};
  if (input.trustStates !== undefined) {
    const values = uniqueStrings(input.trustStates, 3, /^[a-z]+$/);
    if (!values || values.some((item) => !TRUST_STATES.has(item as SecurityTrustState))) return null;
    conditions.trustStates = values as SecurityTrustState[];
  }
  if (input.reasons !== undefined) {
    const values = uniqueStrings(input.reasons, 100, REASON);
    if (!values) return null;
    conditions.reasons = values;
  }
  if (input.channels !== undefined) {
    const values = uniqueStrings(input.channels, 3, /^[a-z]+$/);
    if (!values || values.some((item) => !CHANNELS.has(item as SecurityChannel))) return null;
    conditions.channels = values as SecurityChannel[];
  }
  if (input.clientIds !== undefined) {
    const values = uniqueStrings(input.clientIds, 50000, CLIENT_ID);
    if (!values) return null;
    conditions.clientIds = values;
  }
  for (const key of ["minVersionCode", "maxVersionCode"] as const) {
    if (input[key] === undefined) continue;
    const number = input[key];
    if (typeof number !== "number" || !Number.isSafeInteger(number) || number < 0) return null;
    conditions[key] = number;
  }
  if (conditions.minVersionCode !== undefined && conditions.maxVersionCode !== undefined &&
      conditions.minVersionCode > conditions.maxVersionCode) return null;
  return conditions;
}

function parseRule(value: unknown): SecurityRule | null {
  if (!value || typeof value !== "object") return null;
  const input = value as Record<string, unknown>;
  const id = typeof input.id === "string" && ID.test(input.id) ? input.id : null;
  const name = boundedString(input.name, 120);
  const conditions = parseConditions(input.conditions);
  if (!id || !name || !conditions || typeof input.enabled !== "boolean" ||
      typeof input.blockUpdates !== "boolean" ||
      typeof input.priority !== "number" || !Number.isInteger(input.priority) || input.priority < 0 || input.priority > 10000) {
    return null;
  }
  let noticeId: string | undefined;
  if (input.noticeId !== undefined) {
    if (typeof input.noticeId !== "string" || !ID.test(input.noticeId)) return null;
    noticeId = input.noticeId;
  }
  return { id, name, enabled: input.enabled, priority: input.priority, conditions, blockUpdates: input.blockUpdates, ...(noticeId ? { noticeId } : {}) };
}

export function parseSecurityCatalog(input: unknown, revision: number, now = new Date().toISOString(), origin?: string): SecurityCatalog | null {
  if (!input || typeof input !== "object") return null;
  const value = input as Record<string, unknown>;
  if (typeof value.enabled !== "boolean" || !Array.isArray(value.notices) || !Array.isArray(value.rules) ||
      value.notices.length > 200 || value.rules.length > 200) return null;
  const notices = value.notices.map((notice) => parseNotice(notice, origin));
  const rules = value.rules.map(parseRule);
  if (notices.some((item) => item === null) || rules.some((item) => item === null)) return null;
  const safeNotices = notices as SecurityNotice[];
  const safeRules = rules as SecurityRule[];
  if (new Set(safeNotices.map((item) => item.id)).size !== safeNotices.length ||
      new Set(safeRules.map((item) => item.id)).size !== safeRules.length) return null;
  const noticeIds = new Set(safeNotices.map((item) => item.id));
  if (safeRules.some((rule) => rule.noticeId !== undefined && !noticeIds.has(rule.noticeId))) return null;
  return {
    schemaVersion: SECURITY_SCHEMA_VERSION,
    revision,
    updatedAt: now,
    enabled: value.enabled,
    notices: safeNotices,
    rules: safeRules,
  };
}

export function isSecurityCatalog(value: unknown, origin?: string): value is SecurityCatalog {
  if (!value || typeof value !== "object") return false;
  const catalog = value as Record<string, unknown>;
  if (catalog.schemaVersion !== SECURITY_SCHEMA_VERSION ||
      typeof catalog.revision !== "number" || !Number.isSafeInteger(catalog.revision) || catalog.revision < 0 ||
      typeof catalog.updatedAt !== "string" || !Number.isFinite(Date.parse(catalog.updatedAt))) return false;
  return parseSecurityCatalog(catalog, catalog.revision, catalog.updatedAt, origin) !== null;
}

export async function readSecurityCatalog(env: Env, key: string): Promise<SecurityCatalog | null> {
  const object = await env.META.get(key);
  if (!object) return null;
  try {
    const value: unknown = await object.json();
    return isSecurityCatalog(value, env.UPDATE_API_BASE) ? value : null;
  } catch {
    return null;
  }
}

export async function writeSecurityCatalog(bucket: R2Bucket, key: string, catalog: SecurityCatalog): Promise<void> {
  await putJson(bucket, key, catalog);
}

export function parseSecurityEvidence(input: unknown): SecurityEvidence | null {
  if (!input || typeof input !== "object") return null;
  const value = input as Record<string, unknown>;
  const trust = value.trust as SecurityTrustState;
  const channel = value.channel as SecurityChannel;
  const reasons = uniqueStrings(value.reasons ?? [], 100, REASON);
  if (!TRUST_STATES.has(trust) || !CHANNELS.has(channel) ||
      typeof value.versionCode !== "number" || !Number.isSafeInteger(value.versionCode) || value.versionCode < 0 ||
      !reasons) return null;
  const clientId = value.clientId === undefined ? undefined : value.clientId;
  if (clientId !== undefined && (typeof clientId !== "string" || !CLIENT_ID.test(clientId))) return null;
  return { ...(clientId ? { clientId } : {}), channel, versionCode: value.versionCode, trust, reasons };
}

export function evaluateSecurity(catalog: SecurityCatalog | null, evidence: SecurityEvidence): SecurityDecision {
  if (!catalog?.enabled) return { blocked: false, notice: null, matchedRule: null };
  const notices = new Map(catalog.notices.map((notice) => [notice.id, notice]));
  const rules = catalog.rules
    .filter((rule) => rule.enabled)
    .sort((left, right) => right.priority - left.priority || left.id.localeCompare(right.id));
  for (const rule of rules) {
    const conditions = rule.conditions;
    if (conditions.trustStates?.length && !conditions.trustStates.includes(evidence.trust)) continue;
    if (conditions.channels?.length && !conditions.channels.includes(evidence.channel)) continue;
    if (conditions.reasons?.length && !conditions.reasons.some((reason) => evidence.reasons.includes(reason))) continue;
    if (conditions.minVersionCode !== undefined && evidence.versionCode < conditions.minVersionCode) continue;
    if (conditions.maxVersionCode !== undefined && evidence.versionCode > conditions.maxVersionCode) continue;
    if (conditions.clientIds?.length && (!evidence.clientId || !conditions.clientIds.includes(evidence.clientId))) continue;
    const notice = rule.noticeId ? notices.get(rule.noticeId) ?? null : null;
    return { blocked: rule.blockUpdates, notice, matchedRule: rule };
  }
  return { blocked: false, notice: null, matchedRule: null };
}

export async function publishSecurityCatalog(env: Env, draft: SecurityCatalog): Promise<SecurityCatalog> {
  const published = await readSecurityCatalog(env, SECURITY_PUBLISHED_KEY);
  const now = new Date().toISOString();
  const next: SecurityCatalog = {
    ...draft,
    revision: Math.max(draft.revision, published?.revision ?? 0) + 1,
    updatedAt: now,
  };
  await recordSecurityRevision(env, next);
  return next;
}

export async function disableSecurityCatalog(env: Env): Promise<SecurityCatalog | null> {
  const published = await readSecurityCatalog(env, SECURITY_PUBLISHED_KEY);
  if (!published) return null;
  const disabled: SecurityCatalog = {
    ...published,
    enabled: false,
    revision: published.revision + 1,
    updatedAt: new Date().toISOString(),
  };
  await recordSecurityRevision(env, disabled);
  return disabled;
}

async function recordSecurityRevision(env: Env, catalog: SecurityCatalog): Promise<void> {
  await writeSecurityCatalog(env.META, SECURITY_PUBLISHED_KEY, catalog);
  await putJson(
    env.META,
    `apps/diplay/android/security/history/${String(catalog.revision).padStart(8, "0")}.json`,
    catalog,
  );
}
