/**
 * 基于 adb 子进程的传输实现（对应 Kotlin AdbProcessTransport，Node 侧无 adblib 等价物）。
 * 零第三方依赖，依赖本机已安装的 platform-tools。
 *
 * 与桌面版差异：exec 的超时先于读取输出生效（桌面版 readText 先阻塞、超时分支不可达，
 * 见仓库分析结论），此处用 kill 兜底保证协程必然返回。
 */
import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process'
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { parseDeviceLine, parsePsOutput } from '../core/AdbOutputParser'
import { DeviceInfo, LogEntry, LogLevel, ProcessInfo } from '../core/LogEntry'
import { parseThreadtimeLine } from '../core/ThreadtimeParser'

export interface LogStreamHandlers {
  onEntry: (entry: LogEntry) => void
  /** 流结束（进程退出/设备断开）；主动取消不触发 */
  onEnd: (error: string | null) => void
}

const EXEC_TIMEOUT_MS = 15_000

export class AdbClient {
  readonly adbExecutable: string
  private readonly streams = new Set<ChildProcessWithoutNullStreams>()

  constructor(adbPathOverride?: string) {
    const override = adbPathOverride?.trim()
    this.adbExecutable = override ? override : resolveDefaultAdb()
  }

  async listDevices(): Promise<DeviceInfo[]> {
    const out = await this.exec(['devices', '-l'])
    return out.split(/\r?\n/)
      .slice(1) // 跳过 "List of devices attached"
      .map(l => l.trim())
      .filter(l => l.length > 0)
      .map(parseDeviceLine)
      .filter((d): d is DeviceInfo => d !== null)
  }

  async listProcesses(serial: string): Promise<ProcessInfo[]> {
    const raw = await this.exec(['-s', serial, 'shell', 'ps'])
    return parsePsOutput(raw)
  }

  async pidOf(serial: string, processName: string): Promise<number | null> {
    const out = await this.exec(['-s', serial, 'shell', 'pidof', '-s', processName])
    const pid = Number.parseInt(out.trim(), 10)
    return Number.isFinite(pid) ? pid : null
  }

  async clearLogcat(serial: string): Promise<void> {
    await this.exec(['-s', serial, 'logcat', '-c'])
  }

  /**
   * 实时日志流；只读 stdout（与桌面版一致，忽略 stderr）。
   * 返回取消函数：移除监听并杀掉子进程，保证取消后不再回调。
   */
  streamLogcat(serial: string, pid: number | null, handlers: LogStreamHandlers): () => void {
    const args = ['-s', serial, 'logcat', '-v', 'threadtime']
    if (pid !== null) args.push(`--pid=${pid}`)

    const child = spawn(this.adbExecutable, args)
    this.streams.add(child)
    let previousLevel: LogLevel | null = null
    let buffer = ''
    let closed = false

    const finish = (error: string | null) => {
      if (closed) return
      closed = true
      this.streams.delete(child)
      handlers.onEnd(error)
    }

    child.stdout.setEncoding('utf8')
    child.stdout.on('data', (chunk: string) => {
      buffer += chunk
      let index: number
      while ((index = buffer.indexOf('\n')) >= 0) {
        const line = buffer.slice(0, index).replace(/\r$/, '')
        buffer = buffer.slice(index + 1)
        const entry = parseThreadtimeLine(line, previousLevel)
        if (!entry) continue
        if (!entry.isContinuation) previousLevel = entry.level
        handlers.onEntry(entry)
      }
    })
    child.on('error', e => finish(String(e)))
    child.on('close', code => {
      // logcat --pid 随目标进程退出（code 0）属于正常结束
      finish(code === 0 || code === null ? null : `logcat 退出 (${code})`)
    })

    return () => {
      if (closed) return
      closed = true
      this.streams.delete(child)
      child.stdout.removeAllListeners()
      child.removeAllListeners()
      child.kill()
    }
  }

  dispose(): void {
    for (const child of this.streams) {
      try {
        child.kill()
      } catch {
        // 进程可能已退出
      }
    }
    this.streams.clear()
  }

  /** 短命令执行：合并 stdout/stderr；超时后主动 kill，避免挂死 */
  private exec(args: string[], timeoutMs = EXEC_TIMEOUT_MS): Promise<string> {
    return new Promise((resolve, reject) => {
      const child = spawn(this.adbExecutable, args)
      let output = ''
      let settled = false
      const collect = (chunk: Buffer) => {
        output += chunk.toString('utf8')
      }
      child.stdout.on('data', collect)
      child.stderr.on('data', collect)

      const timer = setTimeout(() => {
        if (settled) return
        settled = true
        child.kill()
        reject(new Error(`adb 执行超时: ${args.join(' ')}`))
      }, timeoutMs)

      child.on('error', e => {
        if (settled) return
        settled = true
        clearTimeout(timer)
        reject(e)
      })
      child.on('close', () => {
        if (settled) return
        settled = true
        clearTimeout(timer)
        resolve(output)
      })
    })
  }
}

/** adb 路径解析：ANDROID_HOME → macOS 默认 SDK 位置 → PATH（对应 Kotlin resolveDefaultAdb） */
export function resolveDefaultAdb(): string {
  const exeName = process.platform === 'win32' ? 'adb.exe' : 'adb'
  const candidates: string[] = []
  for (const env of ['ANDROID_HOME', 'ANDROID_SDK_ROOT']) {
    const home = process.env[env]
    if (home) candidates.push(path.join(home, 'platform-tools', exeName))
  }
  if (process.platform !== 'win32') {
    // GUI 启动的应用不继承 shell 的 PATH/ANDROID_HOME，兜底查默认 SDK 位置
    const home = os.homedir()
    candidates.push(path.join(home, 'Library', 'Android', 'sdk', 'platform-tools', exeName))
    candidates.push(path.join(home, 'Android', 'Sdk', 'platform-tools', exeName))
  }
  const found = candidates.find(c => {
    try {
      return fs.statSync(c).isFile()
    } catch {
      return false
    }
  })
  return found ?? 'adb' // 最后交给 PATH 解析
}
