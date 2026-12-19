/**
 * 子 agent @ 选择的结构化输入规则。
 *
 * @author alex
 * @since 2026-11-07
 */
export interface SubAgentTarget {
  agentId: string;
  revision: number;
}

export interface SubAgentOption extends SubAgentTarget {
  agentType?: 'CODEX' | 'ANTIGRAVITY';
  engine?: string;
  mentionName: string;
  displayName: string;
  description?: string;
  model?: string;
  reasoningEffort?: string;
  workspaceAccess?: string;
  permissionMode?: string;
}

export interface MentionQuery {
  start: number;
  query: string;
}

const TRAILING_MENTION = /(^|[\s])@([a-z0-9-]*)$/i;

export function findTrailingMention(value: string): MentionQuery | null {
  const match = TRAILING_MENTION.exec(value || '');
  if (!match || match.index == null) return null;
  const atOffset = match.index + match[1].length;
  return { start: atOffset, query: match[2] };
}

export function removeTrailingMention(value: string, mention: MentionQuery): string {
  if (!mention || mention.start < 0 || mention.start > value.length) return value;
  return value.slice(0, mention.start);
}

export function filterSubAgentOptions(
  options: ReadonlyArray<SubAgentOption>,
  query: string,
): SubAgentOption[] {
  const normalized = (query || '').trim().toLowerCase();
  return options.filter(option => !normalized
    || option.mentionName.toLowerCase().includes(normalized)
    || option.displayName.toLowerCase().includes(normalized));
}

export function addSubAgentTarget(
  targets: ReadonlyArray<SubAgentTarget>,
  option: SubAgentOption,
): SubAgentTarget[] {
  if (targets.some(target => target.agentId === option.agentId)) {
    return [...targets];
  }
  if (targets.length >= 8) return [...targets];
  return [...targets, { agentId: option.agentId, revision: option.revision }];
}

export function removeSubAgentTarget(
  targets: ReadonlyArray<SubAgentTarget>,
  agentId: string,
): SubAgentTarget[] {
  return targets.filter(target => target.agentId !== agentId);
}

export function formatSubAgentRuntimeSummary(
  option: Pick<SubAgentOption, 'agentType' | 'model' | 'reasoningEffort'>,
): string {
  const model = (option.model || '').trim();
  const effort = (option.reasoningEffort || '').trim();
  if (option.agentType === 'ANTIGRAVITY') {
    if (model && effort) return `Antigravity · ${model} · ${effort}`;
    if (model) return `Antigravity · ${model}`;
    if (effort) return `Antigravity · 默认模型 · ${effort}`;
    return 'Antigravity 默认';
  }
  if (model && effort) return `${model} · ${effort}`;
  if (model) return model;
  if (effort) return `默认模型 · ${effort}`;
  return 'Codex 默认';
}
