/**
 * 基于 adb 协议直连的传输实现（对应桌面版 Kotlin AdblibTransport）：与 adb server
 * 走文本协议（见 AdbProtocol.ts），不再为每条命令启动 adb 子进程。
 *
 * 仍需本机 platform-tools 的 adb 二进制：仅用于确保 adb server 已启动（桌面版同款逻辑）。
 * 装配层应先 probe() 探测，失败则回退到 AdbClient（对应桌面版 Main.kt 的
 * AdblibTransport → AdbProcessTransport 回退链）。
 */
import { spawn } from 'node:child_process'
import { AdbConnection, ServerEndpoint, resolveServerEndpoint } from './AdbProtocol'
import { resolveDefaultAdb } from './AdbClient'
import { AdbTransport, LogStreamHandlers } from './AdbTransport'
import { DeviceInfo, LogLevel, ProcessInfo } from '../core/LogEntry'
import { parseDeviceLine, parsePsOutput } from '../core/AdbOutputParser'
import { parseThreadtimeLine } from '../core/ThreadtimeParser'

export interface AdbProtocolClientOptions {
  /** adb 可执行文件路径（用于拉起 server 与展示），缺省自动解析（同 AdbClient） */
  adbPath?: string
  /** adb server 地址覆盖，缺省读 ANDROID_ADB_SERVER_ADDRESS */
  serverHost?: string
  /** adb server 端口覆盖，缺省读 ANDROID_ADB_SERVER_PORT */
  serverPort?: number
}

const CONNECT_TIMEOUT_MS = 10_000
const EXEC_TIMEOUT_MS = 15_000
const SERVER_START_TIMEOUT_MS = 15_000

export class AdbProtocolClient implements AdbTransport {
  readonly adbExecutable: string
  private readonly adbPath: string
  private readonly endpoint: ServerEndpoint
  private readonly connections = new Set<AdbConnection>()

  constructor(options: AdbProtocolClientOptions = {}) {
    this.adbPath = options.adbPath?.trim() || resolveDefaultAdb()
    // 与桌面版 AdblibTransport.adbExecutable 的展示约定一致
    this.adbExecutable = `adblib · ${this.adbPath}`
    const base = resolveServerEndpoint()
    this.endpoint = {
      host: options.serverHost?.trim() || base.host,
      port: options.serverPort ?? base.port,
    }
  }

  /**
   * 探测协议通道可用：确保 adb server 已启动并完成一次 host:version 请求。
   * 失败时装配层回退子进程实现。
   */
  async probe(): Promise<void> {
    const conn = await this.connectEnsureServer()
    try {
      conn.writeService('host:version')
      await conn.expectOkay(EXEC_TIMEOUT_MS)
      await conn.readPrefixedPayload(EXEC_TIMEOUT_MS)
    } finally {
      conn.destroy()
    }
  }

  async listDevices(): Promise<DeviceInfo[]> {
    const conn = await this.connectEnsureServer()
    try {
      conn.writeService('host:devices-l')
      await conn.expectOkay(EXEC_TIMEOUT_MS)
      const payload = await conn.readPrefixedPayload(EXEC_TIMEOUT_MS)
      // 协议响应无 "List of devices attached" 表头，防御性跳过以防 server 版本差异
      return payload.split(/\r?\n/)
        .map(l => l.trim())
        .filter(l => l.length > 0 && !l.startsWith('List of devices'))
        .map(parseDeviceLine)
        .filter((d): d is DeviceInfo => d !== null)
    } finally {
      conn.destroy()
    }
  }

  async listProcesses(serial: string): Promise<ProcessInfo[]> {
    return parsePsOutput(await this.shellText(serial, 'ps'))
  }

  async pidOf(serial: string, processName: string): Promise<number | null> {
    const out = await this.shellText(serial, `pidof -s ${processName}`)
    const pid = Number.parseInt(out.trim(), 10)
    return Number.isFinite(pid) ? pid : null
  }

  async clearLogcat(serial: string): Promise<void> {
    await this.shellText(serial, 'logcat -c')
  }

  /**
   * 实时日志流；只读 stdout（与桌面版一致，忽略 stderr）。
   * 返回取消函数：销毁底层连接，保证取消后不再回调（对应子进程版杀进程）。
   */
  streamLogcat(serial: string, pid: number | null, handlers: LogStreamHandlers): () => void {
    const command = pid === null ? 'logcat -v threadtime' : `logcat -v threadtime --pid=${pid}`
    let closed = false
    let conn: AdbConnection | null = null
    let previousLevel: LogLevel | null = null
    let buffer = ''

    const detach = () => {
      if (conn) {
        this.connections.delete(conn)
        conn.destroy()
        conn = null
      }
    }

    const finish = (error: string | null) => {
      if (closed) return
      closed = true
      detach()
      handlers.onEnd(error)
    }

    this.openDeviceShell(serial, command, EXEC_TIMEOUT_MS)
      .then(c => {
        if (closed) {
          c.destroy()
          return
        }
        conn = c
        this.connections.add(c)
        c.onData(text => {
          buffer += text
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
        c.onError(e => finish(String(e)))
        // EOF = 设备端 logcat 退出（含 --pid 目标进程退出），属正常结束（对应子进程版 code 0/null）
        c.onClose(() => finish(null))
      })
      .catch(e => finish(String(e)))

    return () => {
      if (closed) return
      closed = true
      detach()
    }
  }

  dispose(): void {
    for (const conn of this.connections) {
      try {
        conn.destroy()
      } catch {
        // 连接可能已销毁
      }
    }
    this.connections.clear()
  }

  /** 设备级服务：transport 绑定 + shell 启动；任一阶段失败即销毁连接 */
  private async openDeviceShell(serial: string, command: string, timeoutMs: number): Promise<AdbConnection> {
    const conn = await this.connectEnsureServer()
    try {
      conn.writeService(`host:transport:${serial}`)
      await conn.expectOkay(timeoutMs)
      conn.writeService(`shell:${command}`)
      await conn.expectOkay(timeoutMs)
      return conn
    } catch (e) {
      conn.destroy()
      throw e
    }
  }

  /** 短命令：读到 EOF；超时销毁连接（对应子进程版 exec 超时语义） */
  private async shellText(serial: string, command: string): Promise<string> {
    const conn = await this.openDeviceShell(serial, command, EXEC_TIMEOUT_MS)
    try {
      return await conn.readToEnd(EXEC_TIMEOUT_MS)
    } finally {
      conn.destroy()
    }
  }

  /** 连接被拒绝时拉起 adb server 后重试一次（与官方 adb 客户端行为一致） */
  private async connectEnsureServer(): Promise<AdbConnection> {
    try {
      return await AdbConnection.connect(this.endpoint, CONNECT_TIMEOUT_MS)
    } catch (e) {
      if ((e as NodeJS.ErrnoException).code !== 'ECONNREFUSED') throw e
      await startAdbServer(this.adbPath)
      return await AdbConnection.connect(this.endpoint, CONNECT_TIMEOUT_MS)
    }
  }
}

/** 拉起 adb server（对应桌面版 AdblibTransport.startAdbServer） */
function startAdbServer(adbPath: string): Promise<void> {
  return new Promise((resolve, reject) => {
    const child = spawn(adbPath, ['start-server'])
    let output = ''
    child.stdout.on('data', (c: Buffer) => {
      output += c.toString('utf8')
    })
    child.stderr.on('data', (c: Buffer) => {
      output += c.toString('utf8')
    })
    const timer = setTimeout(() => {
      child.kill()
      reject(new Error('adb start-server 超时'))
    }, SERVER_START_TIMEOUT_MS)
    child.on('error', e => {
      clearTimeout(timer)
      reject(e)
    })
    child.on('close', code => {
      clearTimeout(timer)
      if (code === 0) resolve()
      else reject(new Error(`adb start-server 失败: ${output.trim().slice(0, 300)}`))
    })
  })
}
