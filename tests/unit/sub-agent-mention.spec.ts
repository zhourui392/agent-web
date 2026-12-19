import { describe, expect, it } from 'vitest';
import {
  addSubAgentTarget,
  filterSubAgentOptions,
  findTrailingMention,
  formatSubAgentRuntimeSummary,
  removeSubAgentTarget,
  removeTrailingMention,
  type SubAgentOption,
} from '../../frontend/js/lib/sub-agent-mention';

const options: SubAgentOption[] = [
  { agentId: 'a', revision: 2, mentionName: 'reviewer', displayName: '代码审查', model: 'gpt-5' },
  { agentId: 'b', revision: 1, mentionName: 'tester', displayName: '测试分析', model: 'gpt-5' },
];

describe('sub-agent mention interaction', () => {
  it('finds and removes only a trailing active mention token', () => {
    expect(findTrailingMention('请 @rev')).toEqual({ start: 2, query: 'rev' });
    expect(findTrailingMention('mail@example.com')).toBeNull();
    expect(removeTrailingMention('请 @rev', { start: 2, query: 'rev' })).toBe('请 ');
  });

  it('filters by mention or display name and keeps unique targets', () => {
    expect(filterSubAgentOptions(options, '测试')).toEqual([options[1]]);
    const first = addSubAgentTarget([], options[0]);
    const duplicate = addSubAgentTarget(first, options[0]);
    expect(duplicate).toEqual(first);
    expect(removeSubAgentTarget(duplicate, 'a')).toEqual([]);
  });

  it('formats runtime summary with fallback to Codex defaults', () => {
    expect(formatSubAgentRuntimeSummary({ model: 'gpt-5', reasoningEffort: 'high' }))
      .toBe('gpt-5 · high');
    expect(formatSubAgentRuntimeSummary({ model: 'gpt-5', reasoningEffort: '' }))
      .toBe('gpt-5');
    expect(formatSubAgentRuntimeSummary({ model: '', reasoningEffort: 'low' }))
      .toBe('默认模型 · low');
    expect(formatSubAgentRuntimeSummary({ model: '  ', reasoningEffort: '' }))
      .toBe('Codex 默认');
    expect(formatSubAgentRuntimeSummary({ agentType: 'ANTIGRAVITY', model: '', reasoningEffort: '' }))
      .toBe('Antigravity 默认');
    expect(formatSubAgentRuntimeSummary({
      agentType: 'ANTIGRAVITY',
      model: 'gemini-4-neon-high',
      reasoningEffort: 'high',
    })).toBe('Antigravity · gemini-4-neon-high · high');
    expect(formatSubAgentRuntimeSummary({
      agentType: 'ANTIGRAVITY',
      model: 'gemini-4-neon-high',
      reasoningEffort: '',
    })).toBe('Antigravity · gemini-4-neon-high');
  });
});
