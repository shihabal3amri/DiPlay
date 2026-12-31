import sitemap from '@astrojs/sitemap';
import vue from '@astrojs/vue';
import { defineConfig } from 'astro/config';

export default defineConfig({
  site: process.env.UPDATE_API_BASE || 'http://localhost:4321',
  integrations: [vue(), sitemap({ filter: (page) => !page.includes('/admin') })],
  build: { inlineStylesheets: 'auto' }
});
