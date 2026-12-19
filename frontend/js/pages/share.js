/**
 * 分享页 entry。挂载 Share.vue 组件到 #app。
 *
 * @author zhourui(V33215020)
 */
import { createApp } from 'vue';
import 'element-plus/dist/index.css';
import 'element-plus/theme-chalk/dark/css-vars.css';
import 'highlight.js/styles/github-dark-dimmed.css';
import '../styles/design-system.css';
import { initTheme } from '../lib/theme.js';
import { setupElementPlus } from '../element-plus-setup.js';
import Share from './Share.vue';

initTheme();

const app = createApp(Share);
setupElementPlus(app);
app.mount('#app');
