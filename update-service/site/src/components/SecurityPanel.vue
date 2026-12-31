<script setup lang="ts">
import { onMounted, ref } from 'vue';

type TrustState = 'official' | 'unknown' | 'untrusted';
type Channel = 'stable' | 'beta' | 'alpha';
type Severity = 'info' | 'warning' | 'critical';
type Display = 'ALWAYS' | 'ONCE' | 'ONCE_PER_DAY' | 'ONCE_PER_VERSION';
type Notice = {
  id: string;
  title: string;
  message: string;
  severity: Severity;
  display: Display;
  dismissible: boolean;
  action?: { label: string; url: string };
};
type Conditions = {
  trustStates?: TrustState[];
  reasons?: string[];
  channels?: Channel[];
  minVersionCode?: number;
  maxVersionCode?: number;
  clientIds?: string[];
};
type Rule = {
  id: string;
  name: string;
  enabled: boolean;
  priority: number;
  conditions: Conditions;
  blockUpdates: boolean;
  noticeId?: string;
};
type Catalog = {
  schemaVersion?: number;
  revision?: number;
  updatedAt?: string;
  enabled: boolean;
  notices: Notice[];
  rules: Rule[];
};
type Preview = {
  blocked: boolean;
  notice: Notice | null;
  matchedRule?: { id: string; name: string; priority: number } | null;
  catalogRevision?: number;
  catalogEnabled?: boolean;
};

const props = defineProps<{
  request: (path: string, init?: RequestInit) => Promise<any>;
}>();
const emit = defineEmits<{ unauthorized: [] }>();

const catalog = ref<Catalog>({ enabled: false, notices: [], rules: [] });
const published = ref<Catalog | null>(null);
const message = ref('');
const busy = ref(false);
const preview = ref<Preview | null>(null);
const previewTrust = ref<TrustState>('untrusted');
const previewReason = ref('certificate_mismatch');
const previewChannel = ref<Channel>('beta');
const previewVersionCode = ref(5006);
const previewClientId = ref('');

function failure(cause: unknown) {
  if (cause instanceof Error && cause.message === 'unauthorized') {
    emit('unauthorized');
    return '登录已失效';
  }
  return cause instanceof Error ? cause.message : '请求失败';
}

async function load() {
  busy.value = true;
  try {
    const body = await props.request('/api/v1/admin/security');
    catalog.value = body.draft ?? { enabled: false, notices: [], rules: [] };
    published.value = body.published ?? null;
  } catch (cause) {
    message.value = failure(cause);
  } finally {
    busy.value = false;
  }
}

function nextId(prefix: string, values: Array<{ id: string }>) {
  let serial = values.length + 1;
  const used = new Set(values.map((value) => value.id));
  while (used.has(`${prefix}-${serial}`)) serial += 1;
  return `${prefix}-${serial}`;
}

function addRule() {
  const id = nextId('rule', catalog.value.rules);
  const serial = Number(id.slice('rule-'.length));
  catalog.value.rules.push({
    id,
    name: `安全规则 ${serial}`,
    enabled: false,
    priority: serial * 10,
    conditions: { trustStates: ['untrusted'] },
    blockUpdates: true,
  });
}

function addNotice() {
  const id = nextId('notice', catalog.value.notices);
  const serial = Number(id.slice('notice-'.length));
  catalog.value.notices.push({
    id,
    title: '你安装的 DiPlay 可能被修改过',
    message: '你安装的 DiPlay 与官方版本的签名不一致，可能被重新打包或篡改。请从当前下载站重新安装官方版本。',
    severity: 'warning',
    display: 'ONCE_PER_DAY',
    dismissible: true,
  });
}

function removeRule(index: number) {
  catalog.value.rules.splice(index, 1);
}

function removeNotice(index: number) {
  catalog.value.notices.splice(index, 1);
}

function cleanConditions(input: Conditions): Conditions {
  const conditions: Conditions = {
    ...(input.trustStates?.length ? { trustStates: [...input.trustStates] } : {}),
    ...(input.channels?.length ? { channels: [...input.channels] } : {}),
    ...(input.reasons?.length ? { reasons: [...input.reasons] } : {}),
    ...(input.clientIds?.length ? { clientIds: [...input.clientIds] } : {}),
  };
  for (const key of ['minVersionCode', 'maxVersionCode'] as const) {
    const value = input[key];
    if (typeof value === 'number' && Number.isSafeInteger(value) && value >= 0) {
      conditions[key] = value;
    }
  }
  return conditions;
}

function draftPayload() {
  return {
    enabled: catalog.value.enabled,
    notices: catalog.value.notices.map(({ action: _action, ...notice }) => notice),
    rules: catalog.value.rules.map((rule) => ({
      ...rule,
      conditions: cleanConditions(rule.conditions),
      ...(rule.noticeId ? { noticeId: rule.noticeId } : { noticeId: undefined }),
    })),
  };
}

async function saveDraft() {
  busy.value = true;
  message.value = '';
  try {
    const body = await props.request('/api/v1/admin/security', {
      method: 'PUT',
      body: JSON.stringify(draftPayload()),
    });
    catalog.value = body.draft;
    message.value = '草稿已保存';
  } catch (cause) {
    message.value = failure(cause);
  } finally {
    busy.value = false;
  }
}

async function publish() {
  const state = catalog.value.enabled ? '启用' : '关闭';
  if (!window.confirm(`发布已保存的安全告警草稿？发布后策略状态为“${state}”。`)) return;
  busy.value = true;
  message.value = '';
  try {
    const body = await props.request('/api/v1/admin/security', {
      method: 'POST',
      body: JSON.stringify({ action: 'publish' }),
    });
    published.value = body.published;
    catalog.value = body.published;
    message.value = `已发布 revision ${body.published.revision}`;
  } catch (cause) {
    message.value = failure(cause);
  } finally {
    busy.value = false;
  }
}

async function disablePublished() {
  if (!window.confirm('立即关闭已发布的安全告警？')) return;
  busy.value = true;
  message.value = '';
  try {
    const body = await props.request('/api/v1/admin/security', {
      method: 'POST',
      body: JSON.stringify({ action: 'disable' }),
    });
    published.value = body.published;
    message.value = '已关闭已发布的安全告警';
  } catch (cause) {
    message.value = failure(cause);
  } finally {
    busy.value = false;
  }
}

async function runPreview() {
  message.value = '';
  preview.value = null;
  try {
    preview.value = await props.request('/api/v1/admin/security/preview', {
      method: 'POST',
      body: JSON.stringify({
        source: 'draft',
        evidence: {
          trust: previewTrust.value,
          reasons: previewReason.value.split(',').map((item) => item.trim()).filter(Boolean),
          channel: previewChannel.value,
          versionCode: previewVersionCode.value,
          ...(previewClientId.value.trim() ? { clientId: previewClientId.value.trim() } : {}),
        },
      }),
    });
  } catch (cause) {
    message.value = failure(cause);
  }
}

function trustLabel(value: TrustState) {
  return value === 'official' ? '官方构建' : value === 'untrusted' ? '不可信构建' : '未知构建';
}

onMounted(() => {
  void load();
});
</script>

<template>
  <section class="security-panel" aria-label="安全告警管理">
    <div class="security-toolbar">
      <div>
        <h2>安全告警</h2>
        <p class="release-meta">
          草稿 revision {{ catalog.revision ?? 0 }} · 已发布 revision
          {{ published?.revision ?? '无' }} ·
          {{ published?.enabled ? '已启用' : '未启用' }}
        </p>
      </div>
      <div class="security-actions">
        <button class="btn secondary btn--compact" type="button" :disabled="busy" @click="addRule">
          添加规则
        </button>
        <button class="btn secondary btn--compact" type="button" :disabled="busy" @click="addNotice">
          添加文案
        </button>
        <button class="btn secondary btn--compact" type="button" :disabled="busy" @click="saveDraft">
          保存草稿
        </button>
        <button class="btn primary btn--compact" type="button" :disabled="busy" @click="publish">
          发布
        </button>
        <button class="btn danger btn--compact" type="button" :disabled="busy" @click="disablePublished">
          立即关闭告警
        </button>
      </div>
    </div>

    <p v-if="message" class="admin-message" role="status">{{ message }}</p>

    <section class="security-section">
      <header class="security-section-head">
        <div>
          <h3>告警规则</h3>
          <p>同类条件内多选取并集，不同类别之间取交集；优先级高的规则先匹配。</p>
        </div>
        <label class="inline-check">
          <input v-model="catalog.enabled" type="checkbox" />
          启用安全策略
        </label>
      </header>

      <div v-if="!catalog.rules.length" class="state-card">
        <div><h3>暂无规则</h3><p>添加规则后，可针对构建状态、原因、渠道和版本配置告警。</p></div>
      </div>

      <article v-for="(rule, index) in catalog.rules" :key="rule.id" class="security-card">
        <div class="security-card-head">
          <label>
            规则 ID
            <input v-model.trim="rule.id" type="text" />
          </label>
          <label>
            名称
            <input v-model.trim="rule.name" type="text" />
          </label>
          <label>
            优先级
            <input v-model.number="rule.priority" type="number" min="0" max="10000" />
          </label>
          <label class="inline-check">
            <input v-model="rule.enabled" type="checkbox" />
            启用
          </label>
          <button class="btn danger btn--compact" type="button" @click="removeRule(index)">删除</button>
        </div>

        <div class="security-grid">
          <label>
            构建状态
            <select v-model="rule.conditions.trustStates" multiple size="3">
              <option value="official">官方构建</option>
              <option value="unknown">未知构建</option>
              <option value="untrusted">不可信构建</option>
            </select>
          </label>
          <label>
            渠道
            <select v-model="rule.conditions.channels" multiple size="4">
              <option value="stable">正式版</option>
              <option value="beta">内测版</option>
              <option value="alpha">Alpha 版</option>
            </select>
          </label>
          <label>
            失败原因（逗号分隔）
            <input
              :value="(rule.conditions.reasons ?? []).join(', ')"
              type="text"
              @input="rule.conditions.reasons = ($event.target as HTMLInputElement).value.split(',').map((item) => item.trim()).filter(Boolean)"
            />
          </label>
          <label>
            最小 versionCode
            <input v-model.number="rule.conditions.minVersionCode" type="number" min="0" />
          </label>
          <label>
            最大 versionCode
            <input v-model.number="rule.conditions.maxVersionCode" type="number" min="0" />
          </label>
          <label>
            指定 Client ID（逗号分隔）
            <input
              :value="(rule.conditions.clientIds ?? []).join(', ')"
              type="text"
              @input="rule.conditions.clientIds = ($event.target as HTMLInputElement).value.split(',').map((item) => item.trim()).filter(Boolean)"
            />
          </label>
          <label>
            匹配后的文案
            <select v-model="rule.noticeId">
              <option value="">不显示弹窗</option>
              <option v-for="notice in catalog.notices" :key="notice.id" :value="notice.id">
                {{ notice.title }}（{{ notice.id }}）
              </option>
            </select>
          </label>
          <label class="inline-check">
            <input v-model="rule.blockUpdates" type="checkbox" />
            阻止获取更新信息
          </label>
        </div>
      </article>
    </section>

    <section class="security-section">
      <header class="security-section-head">
        <div>
          <h3>弹窗文案</h3>
          <p>只支持纯文本、固定等级和允许的 MGULU 官网链接。</p>
        </div>
      </header>

      <article v-for="(notice, index) in catalog.notices" :key="notice.id" class="security-card">
        <div class="security-card-head">
          <label>文案 ID<input v-model.trim="notice.id" type="text" /></label>
          <label>标题<input v-model.trim="notice.title" type="text" maxlength="200" /></label>
          <label>
            等级
            <select v-model="notice.severity">
              <option value="info">提示</option>
              <option value="warning">警告</option>
              <option value="critical">严重</option>
            </select>
          </label>
          <button class="btn danger btn--compact" type="button" @click="removeNotice(index)">删除</button>
        </div>
        <label>
          正文
          <textarea v-model="notice.message" rows="3" maxlength="4000" />
        </label>
        <div class="security-grid">
          <label>
            显示频率
            <select v-model="notice.display">
              <option value="ALWAYS">每次</option>
              <option value="ONCE">仅一次</option>
              <option value="ONCE_PER_DAY">每天一次</option>
              <option value="ONCE_PER_VERSION">每版本一次</option>
            </select>
          </label>
          <label class="inline-check">
            <input v-model="notice.dismissible" type="checkbox" />
            允许用户关闭
          </label>
        </div>
      </article>
    </section>

    <section class="security-section">
      <header class="security-section-head">
        <div><h3>规则预览</h3><p>使用已保存草稿模拟一次客户端检查。</p></div>
      </header>
      <div class="security-grid">
        <label>
          构建状态
          <select v-model="previewTrust">
            <option value="official">官方构建</option>
            <option value="unknown">未知构建</option>
            <option value="untrusted">不可信构建</option>
          </select>
        </label>
        <label>失败原因<input v-model="previewReason" type="text" /></label>
        <label>
          渠道
          <select v-model="previewChannel">
            <option value="stable">正式版</option>
            <option value="beta">内测版</option>
            <option value="alpha">Alpha 版</option>
          </select>
        </label>
        <label>versionCode<input v-model.number="previewVersionCode" type="number" min="0" /></label>
        <label>Client ID<input v-model="previewClientId" type="text" /></label>
        <button class="btn secondary" type="button" @click="runPreview">运行预览</button>
      </div>
      <div v-if="preview" class="preview-result">
        <p><strong>{{ preview.blocked ? '会阻止更新' : '允许更新' }}</strong></p>
        <p>匹配规则：{{ preview.matchedRule?.name ?? '无' }}</p>
        <div v-if="preview.notice" class="preview-dialog">
          <small>{{ preview.notice.severity }} · {{ preview.notice.display }}</small>
          <h4>{{ preview.notice.title }}</h4>
          <p>{{ preview.notice.message }}</p>
        </div>
      </div>
    </section>
  </section>
</template>

<style scoped>
.security-panel { display: grid; gap: 18px; }
.security-toolbar, .security-section-head, .security-card-head {
  display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; flex-wrap: wrap;
}
.security-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.security-section { display: grid; gap: 12px; }
.security-section h3, .security-toolbar h2 { margin: 0; }
.security-section-head p, .security-toolbar p { margin: 4px 0 0; color: var(--muted, #6b7280); }
.security-card {
  display: grid; gap: 12px; padding: 16px; border: 1px solid var(--border, #d7dce3);
  border-radius: 8px; background: var(--surface, #fff);
}
.security-card label { display: grid; gap: 6px; font-size: 13px; }
.security-card input, .security-card select, .security-card textarea {
  width: 100%; box-sizing: border-box; padding: 8px 10px; border: 1px solid var(--border, #d7dce3); border-radius: 6px;
}
.security-card select[multiple] {
  min-height: 108px;
  padding-right: 10px;
  appearance: auto;
  background-image: none;
}
.security-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: 12px; }
.inline-check { display: flex !important; align-items: center; gap: 8px; }
.inline-check input { width: auto; }
.preview-result { display: grid; gap: 8px; }
.preview-dialog {
  max-width: 560px; padding: 20px; border-radius: 8px; background: #111a2b; color: #f8fafc;
  border: 1px solid #334155;
}
.preview-dialog p { white-space: pre-wrap; line-height: 1.5; }
</style>
