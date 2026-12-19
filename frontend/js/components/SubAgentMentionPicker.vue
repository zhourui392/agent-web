<template>
  <div class="sub-agent-mention-picker" data-test="sub-agent-picker">
    <div v-if="selectedOptions.length" class="sub-agent-chips">
      <el-tag
        v-for="option in selectedOptions"
        :key="option.agentId"
        closable
        effect="plain"
        @close="remove(option.agentId)"
      >
        @{{ option.mentionName }} · {{ option.displayName }}
      </el-tag>
    </div>
    <div v-if="popupVisible" class="sub-agent-popup" data-test="sub-agent-popup">
      <button
        v-for="(option, index) in candidates"
        :key="option.agentId"
        type="button"
        :class="{ active: index === activeIndex }"
        @mousedown.prevent="select(option)"
      >
        <strong>@{{ option.mentionName }}</strong>
        <span>{{ option.displayName }}</span>
        <small>{{ formatSubAgentRuntimeSummary(option) }}</small>
      </button>
      <div v-if="!candidates.length" class="sub-agent-empty">没有可用子 agent</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import {
  addSubAgentTarget,
  filterSubAgentOptions,
  findTrailingMention,
  formatSubAgentRuntimeSummary,
  removeSubAgentTarget,
  removeTrailingMention,
  type SubAgentOption,
  type SubAgentTarget,
} from '../lib/sub-agent-mention.js';

const props = defineProps<{
  modelValue: string;
  targets: ReadonlyArray<SubAgentTarget>;
  disabled?: boolean;
}>();

const emit = defineEmits<{
  (event: 'update:modelValue', value: string): void;
  (event: 'update:targets', value: SubAgentTarget[]): void;
}>();

const options = ref<SubAgentOption[]>([]);
const activeIndex = ref(0);
const mention = computed(() => findTrailingMention(props.modelValue));
const popupVisible = computed(() => !props.disabled && mention.value !== null && options.value.length >= 0);
const candidates = computed(() => mention.value
  ? filterSubAgentOptions(options.value, mention.value.query)
  : []);
const selectedOptions = computed(() => props.targets.map(target => {
  const found = options.value.find(option => option.agentId === target.agentId
    && option.revision === target.revision);
  return found || {
    agentId: target.agentId,
    revision: target.revision,
    mentionName: target.agentId.slice(0, 8),
    displayName: '已选子 agent',
  } as SubAgentOption;
}));

watch(candidates, () => { activeIndex.value = 0; });
async function loadOptions(): Promise<void> {
  try {
    const response = await fetch('/api/sub-agents');
    if (!response.ok) return;
    const values = await response.json();
    options.value = Array.isArray(values) ? values : [];
  } catch {
    options.value = [];
  }
}

function select(option: SubAgentOption): void {
  const current = mention.value;
  if (!current) return;
  emit('update:modelValue', removeTrailingMention(props.modelValue, current).trimEnd());
  emit('update:targets', addSubAgentTarget(props.targets, option));
  activeIndex.value = 0;
}

function remove(agentId: string): void {
  emit('update:targets', removeSubAgentTarget(props.targets, agentId));
}

function onKeydown(event: KeyboardEvent): void {
  if (!popupVisible.value) return;
  if (event.key === 'ArrowDown') {
    event.preventDefault();
    activeIndex.value = Math.min(activeIndex.value + 1, Math.max(candidates.value.length - 1, 0));
  } else if (event.key === 'ArrowUp') {
    event.preventDefault();
    activeIndex.value = Math.max(activeIndex.value - 1, 0);
  } else if (event.key === 'Enter' && candidates.value[activeIndex.value]) {
    event.preventDefault();
    select(candidates.value[activeIndex.value]);
  } else if (event.key === 'Escape') {
    emit('update:modelValue', props.modelValue.slice(0, mention.value?.start ?? 0));
  }
}

onMounted(() => {
  loadOptions();
  window.addEventListener('keydown', onKeydown, true);
});
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown, true));
</script>

<style scoped>
.sub-agent-mention-picker { position: relative; }
.sub-agent-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 6px; }
.sub-agent-popup {
  position: absolute;
  z-index: 30;
  left: 0;
  bottom: calc(100% + 10px);
  width: min(420px, calc(100vw - 48px));
  max-height: 260px;
  overflow: auto;
  padding: 5px;
  border: 1px solid var(--aw-border);
  border-radius: var(--aw-radius-md);
  background: var(--aw-bg-elevated);
  box-shadow: var(--aw-shadow-md);
}
.sub-agent-popup button {
  width: 100%;
  display: grid;
  grid-template-columns: auto 1fr auto;
  gap: 8px;
  align-items: center;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--aw-radius-xs);
  background: transparent;
  color: var(--aw-text-primary);
  text-align: left;
  cursor: pointer;
  transition: background-color 0.12s var(--aw-ease);
}
.sub-agent-popup button.active,
.sub-agent-popup button:hover {
  background: var(--aw-bg-subtle);
}
.sub-agent-popup small,
.sub-agent-empty {
  color: var(--aw-text-tertiary);
}
.sub-agent-empty {
  padding: 10px;
  font-size: 12px;
  text-align: center;
}
</style>
