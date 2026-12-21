/**
 * 并行任务收件箱页 entry。挂载 Workflows.vue 到 #app。
 *
 * @author alex
 * @since 2026-12-20
 */
import { createApp } from 'vue';
import 'element-plus/dist/index.css';
import 'element-plus/theme-chalk/dark/css-vars.css';
import '../styles/design-system.css';
import { initTheme } from '../lib/theme.js';
import { setupElementPlus } from '../element-plus-setup.js';
import { installAuthInterceptor } from '../lib/auth-interceptor.js';
import Workflows from './Workflows.vue';

initTheme();
installAuthInterceptor();

const app = createApp(Workflows);
setupElementPlus(app);
app.mount('#app');
