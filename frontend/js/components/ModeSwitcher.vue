<template>
  <el-dropdown trigger="click" @command="onCommand">
    <span :class="['mode-switcher', { 'is-custom': !!modelValue }]" :title="currentLabel" data-test="mode-switcher">
      <el-icon><magic-stick /></el-icon>
      <span class="mode-label">{{ currentLabel }}</span>
      <el-icon><arrow-down /></el-icon>
    </span>
    <template #dropdown>
      <el-dropdown-menu>
        <template v-for="group in groups" :key="group.key">
          <div v-if="group.label" class="group-label">{{ group.label }}</div>
          <el-dropdown-item
            v-for="option in group.options"
            :key="option.value"
            :command="option.value"
            :disabled="disabled"
            :class="{ 'is-active': option.value === modelValue }">
            <div class="option-content">
              <div class="option-label">{{ option.label }}</div>
              <div v-if="option.description" class="option-desc">{{ option.description }}</div>
            </div>
          </el-dropdown-item>
        </template>
        <div class="group-label manage-entry" @click="$emit('manage')">管理对话模式…</div>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<script>
import { ArrowDown, MagicStick } from '@element-plus/icons-vue';

/**
 * 顶部模式切换器：默认 / 我的模式 / 模板库 三组下拉。
 * 模板项由父层负责 fork 后切换（command 透传原始 value）。
 *
 * @author alex
 * @since 2026-08-20
 */
export default {
  name: 'ModeSwitcher',
  components: { ArrowDown, MagicStick },
  props: {
    groups: { type: Array, required: true },
    modelValue: { type: String, default: '' },
    currentLabel: { type: String, default: '默认模式' },
    disabled: { type: Boolean, default: false },
  },
  emits: ['update:modelValue', 'manage'],
  setup(props, { emit }) {
    const onCommand = (value) => {
      emit('update:modelValue', value);
    };
    return { onCommand };
  },
};
</script>

<style scoped>
.mode-switcher {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  cursor: pointer;
  height: 30px;
  padding: 0 9px;
  border-radius: var(--aw-radius-sm);
  border: 1px solid var(--aw-border-subtle);
  background: transparent;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--aw-text-secondary);
  flex-shrink: 0;
  transition: background-color 0.15s var(--aw-ease), border-color 0.15s var(--aw-ease),
    color 0.15s var(--aw-ease);
}
.mode-switcher.is-custom {
  border-color: var(--aw-accent-border);
  background: var(--aw-accent-soft);
  color: var(--aw-accent);
}
.mode-switcher:hover {
  background: var(--aw-bg-subtle);
  border-color: var(--aw-border-strong);
  color: var(--aw-text-primary);
}
.mode-switcher.is-custom:hover {
  background: var(--aw-accent-soft);
  border-color: var(--aw-accent);
  color: var(--aw-accent);
}
.mode-label {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.group-label {
  padding: 6px 12px 3px;
  font-size: 11px;
  font-weight: 600;
  color: var(--aw-text-muted);
}
.manage-entry {
  cursor: pointer;
  color: var(--aw-accent);
  border-top: 1px solid var(--aw-border-subtle);
  margin-top: 4px;
  padding: 8px 12px 6px;
}
.manage-entry:hover {
  background: var(--aw-bg-subtle);
}
.option-content {
  max-width: 320px;
}
.option-label {
  font-size: 13px;
}
.option-desc {
  font-size: 12px;
  color: var(--aw-text-tertiary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.is-active {
  color: var(--aw-accent);
  font-weight: 600;
}
</style>
