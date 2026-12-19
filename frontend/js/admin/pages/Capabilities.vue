<template>
  <admin-shell active="capabilities" @ready="ready = true">
    <div class="view-wrap admin-capability-view">
      <div class="page-heading">
        <div>
          <h2>能力来源</h2>
          <p>管理对话模式使用的命令、Skills 和 MCP 来源。</p>
        </div>
      </div>

      <capability-source-settings v-if="ready" />
    </div>
  </admin-shell>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import AdminShell from '../AdminShell.vue';
import CapabilitySourceSettings from '../components/CapabilitySourceSettings.vue';

const ready = ref(false);
</script>

<style scoped>
.admin-capability-view { max-width: 1280px; }
.page-heading { margin-bottom: 14px; }
.page-heading h2 { margin: 0 0 6px; }
.page-heading p { margin: 0; color: var(--el-text-color-secondary); }
</style>
