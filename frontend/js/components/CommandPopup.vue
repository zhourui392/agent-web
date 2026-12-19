<template>
  <div v-if="commands.length > 0" class="command-popup">
    <div class="command-popup-hint">
      <span>斜杠命令</span>
      <span>↑↓ 选择 · Tab / Enter 填充 · Esc 关闭</span>
    </div>
    <div
      v-for="(cmd, idx) in commands"
      :key="cmd.name"
      class="command-item"
      :class="{ active: idx === selectedIdx }"
      @mousedown.prevent="$emit('select', cmd)"
    >
      <span class="command-name">/{{ cmd.name }}</span>
      <span class="command-desc">{{ cmd.description || cmd.argumentHint }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
interface SlashCommand {
  name: string;
  description?: string;
  argumentHint?: string;
}

defineProps<{ commands: SlashCommand[]; selectedIdx: number }>();
defineEmits<{ (e: 'select', cmd: SlashCommand): void }>();
</script>
