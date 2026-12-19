<template>
  <ConversationComposer
    :model-value="userInput"
    placeholder="输入你的问题，例如：traceId: xxx，问题描述"
    :maximum-length="8000"
    :textarea-rows="3"
    :input-disabled="!workingDir || !runtimeAvailable"
    :can-submit="!!workingDir && !!runtimeAvailable && !!userInput.trim()"
    :submitting="sending"
    :run-active="sending"
    :stopping="false"
    :commands="filteredCommands"
    :command-popup-visible="showCommandPopup"
    :selected-command-index="selectedCommandIdx"
    :sub-agent-targets="subAgentTargets"
    textarea-data-test="chat-input-textarea"
    stop-data-test="chat-stop"
    submit-data-test="chat-submit"
    @update:model-value="val => (userInput = val)"
    @update:sub-agent-targets="val => updateSubAgentTargets(val)"
    @submit="sendMessageStream"
    @stop="stopSession"
    @paste-files="handlePasteFiles"
    @select-command="selectCommand"
    @arrow-up="handleArrowUp"
    @arrow-down="handleArrowDown"
    @escape="hideCommandPopup"
  >
    <template #attachments>
      <PendingImageList :images="pendingImages" @remove="removePendingImage" />
      <div v-if="pendingFile" class="pending-file-card">
        <el-icon><document /></el-icon>
        <span class="pending-file-name" :title="pendingFile.name">{{ pendingFile.name }}</span>
        <span class="pending-file-size">{{ formatChatFileSize(pendingFile.size) }}</span>
        <span class="pending-file-remove" @click="removePendingFile">×</span>
      </div>
    </template>
    <template #left-actions>
      <el-button
        class="composer-tool-btn"
        size="small"
        :disabled="!sessionId || !runtimeAvailable"
        plain
        data-test="chat-start-new-context"
        @click="clearContext"
      >
        <el-icon><refresh-left /></el-icon>
        <span>开始新对话上下文</span>
      </el-button>
      <el-upload
        :http-request="uploadChatImage"
        name="file"
        accept="image/*"
        :show-file-list="false"
        :before-upload="beforeChatImageUpload"
        multiple
      >
        <el-button
          class="composer-tool-btn"
          size="small"
          :disabled="!workingDir || !runtimeAvailable || pendingImages.length >= maxImagesPerMessage"
          plain
        >
          <el-icon><picture /></el-icon>
          <span>图片 ({{ pendingImages.length }}/{{ maxImagesPerMessage }})</span>
        </el-button>
      </el-upload>
      <el-upload
        :http-request="uploadChatFile"
        name="file"
        accept=".log,.txt,.json,.csv,.md,.yaml,.yml,.xml,.properties,.stacktrace,.out,.conf,.ini"
        :show-file-list="false"
        :before-upload="beforeChatFileUpload"
      >
        <el-button
          class="composer-tool-btn"
          size="small"
          :disabled="!workingDir || !runtimeAvailable || !!pendingFile"
          plain
        >
          <el-icon><paperclip /></el-icon>
          <span>{{ pendingFile ? '附件已选' : '附件 (≤5MB)' }}</span>
        </el-button>
      </el-upload>
      <el-switch
        v-if="ragEnabled"
        v-model="ragRecall"
        class="composer-rag-switch"
        size="small"
        active-text="RAG召回"
        inline-prompt
        title="开启后每条消息自动召回历史参考拼到提问中"
      ></el-switch>
    </template>
    <template #footer-hint>
      <span v-if="!workingDir" class="composer-inline-warn">
        <el-icon><warning-filled /></el-icon>
        请先选择工作目录
      </span>
      <span v-else-if="!runtimeAvailable" class="composer-inline-warn">
        <el-icon><warning-filled /></el-icon>
        当前 Agent 不可用，暂时不能继续发送
      </span>
      <span v-else>输入 / 呼出命令 · @ 指定子 Agent · 支持 Ctrl+V 粘贴截图</span>
      <span class="hidden-mobile">Enter 发送 · Ctrl+Enter 换行</span>
    </template>
  </ConversationComposer>
</template>

<script>
import { inject } from 'vue';
import PendingImageList from './PendingImageList.vue';
import ConversationComposer from './conversation/ConversationComposer.vue';

export default {
  name: 'InputArea',
  components: {
    ConversationComposer,
    PendingImageList,
  },
  setup() {
    const s = inject('inputAreaState');
    const a = inject('inputAreaActions');
    return {
      // state (refs/computed — 模板自动解包)
      userInput: s.userInput, sending: s.sending, sessionId: s.sessionId, ragRecall: s.ragRecall,
      workingDir: s.workingDir, ragEnabled: s.ragEnabled,
      runtimeAvailable: s.runtimeAvailable,
      pendingImages: s.pendingImages, pendingFile: s.pendingFile, maxImagesPerMessage: s.maxImagesPerMessage,
      showCommandPopup: s.showCommandPopup, filteredCommands: s.filteredCommands, selectedCommandIdx: s.selectedCommandIdx,
      subAgentTargets: s.subAgentTargets,
      // actions (普通函数)
      handleArrowUp: a.handleArrowUp, handleArrowDown: a.handleArrowDown,
      selectCommand: a.selectCommand, hideCommandPopup: a.hideCommandPopup,
      handlePaste: a.handlePaste, clearContext: a.clearContext,
      stopSession: a.stopSession, sendMessageStream: a.sendMessageStream,
      updateSubAgentTargets: a.updateSubAgentTargets,
      uploadChatImage: a.uploadChatImage, beforeChatImageUpload: a.beforeChatImageUpload, removePendingImage: a.removePendingImage,
      uploadChatFile: a.uploadChatFile, beforeChatFileUpload: a.beforeChatFileUpload, removePendingFile: a.removePendingFile,
      formatChatFileSize: a.formatChatFileSize,
      // paste files handler
      handlePasteFiles: (files) => {
        if (files && files.length > 0) {
          a.handlePaste({ clipboardData: { files: files } });
        }
      },
    };
  },
};
</script>
