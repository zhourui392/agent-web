import { createApp } from 'vue';
import { setupElementPlus } from './element-plus-setup.js';
import 'element-plus/dist/index.css';
import 'element-plus/theme-chalk/dark/css-vars.css';
import 'highlight.js/styles/github-dark-dimmed.css';
import './styles/design-system.css';
import { initTheme } from './lib/theme.js';
import { installAuthInterceptor } from './lib/auth-interceptor.js';
import ChatPanel from './components/chat-panel.vue';
import App from './App.vue';

// 首帧同步应用本地主题，避免浅/深色闪烁
initTheme();

// 全局 401 拦截(模块级副作用,从 lib/auth-interceptor.ts 引入,原内联 IIFE 抽出)
installAuthInterceptor();

const app = createApp(App);
setupElementPlus(app);
// 注册可复用的 ChatPanel 组件 (ES import from components/chat-panel.js)
app.component('ChatPanel', ChatPanel);
app.mount('#app');
