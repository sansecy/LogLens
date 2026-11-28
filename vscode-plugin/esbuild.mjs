import * as esbuild from 'esbuild'
import { cpSync, mkdirSync } from 'node:fs'

const watch = process.argv.includes('--watch')
mkdirSync('dist/web', { recursive: true })

// 扩展宿主：Node CJS，vscode 作为外部模块由运行时提供
const extensionOptions = {
  entryPoints: ['src/extension.ts'],
  bundle: true,
  outfile: 'dist/extension.js',
  external: ['vscode'],
  platform: 'node',
  format: 'cjs',
  target: 'node18',
  sourcemap: true,
  logLevel: 'info',
}

// webview 界面：浏览器 IIFE；与宿主共享 src/core 纯逻辑（过滤在 webview 本地执行）
const webOptions = {
  entryPoints: ['src/webview/main.ts'],
  bundle: true,
  outfile: 'dist/web/main.js',
  platform: 'browser',
  format: 'iife',
  target: 'es2020',
  sourcemap: true,
  logLevel: 'info',
}

// 无头冒烟脚本（node dist/smoke.js）：走真实 AdbClient 验证设备与日志流
const smokeOptions = {
  entryPoints: ['scripts/smoke.ts'],
  bundle: true,
  outfile: 'dist/smoke.js',
  platform: 'node',
  format: 'cjs',
  target: 'node18',
  sourcemap: false,
  logLevel: 'info',
}

if (watch) {
  const contexts = await Promise.all([
    esbuild.context(extensionOptions),
    esbuild.context(webOptions),
  ])
  await Promise.all(contexts.map(c => c.watch()))
  console.log('[watch] 监听文件变化中…')
} else {
  await Promise.all([
    esbuild.build(extensionOptions),
    esbuild.build(webOptions),
    esbuild.build(smokeOptions),
  ])
  cpSync('src/webview/styles.css', 'dist/web/styles.css')
}
