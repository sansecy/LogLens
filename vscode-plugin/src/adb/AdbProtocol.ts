/**
 * adb 客户端→server 文本协议实现（与桌面版 adblib 同层：只连本机 adb server，
 * 不含 USB/无线配对/TLS，那些都在 adb server 进程内）。
 *
 * 协议要点均经本机 adb server 原始 socket 实测核对：
 * - 请求帧 = 4 位十六进制长度 + UTF-8 服务名（如 `000Ehost:devices-l`；小写 hex 实测可用）
 * - 状态帧 = OKAY / FAIL；FAIL 后跟 4 位 hex 长度 + 错误消息
 * - host 级服务（devices-l/version 等）数据自带 4 位 hex 长度前缀，读完即 EOF
 * - 设备级服务须先发 host:transport:<serial>，OKAY 后再发 shell:...，其后为裸流直到 EOF
 * - 一条连接同时只承载一个服务；并发命令需各自开连接（logcat 长流独占一条）
 * - 普通 shell: 合并 stdout/stderr、CRLF 化、无退出码 —— 与桌面版"只读 stdout、忽略
 *   stderr/ExitCode"的行为一致；shell,v2 需 API≥24 设备，实测 API 21 直接 FAIL，不用
 */
import * as net from 'node:net'
import { StringDecoder } from 'node:string_decoder'

export interface ServerEndpoint {
  host: string
  port: number
}

const MAX_PAYLOAD_BYTES = 0x1000000

/** 解析 adb server 地址：ANDROID_ADB_SERVER_ADDRESS / ANDROID_ADB_SERVER_PORT（与官方 adb 客户端一致） */
export function resolveServerEndpoint(env: NodeJS.ProcessEnv = process.env): ServerEndpoint {
  const host = env.ANDROID_ADB_SERVER_ADDRESS?.trim() || '127.0.0.1'
  const raw = env.ANDROID_ADB_SERVER_PORT?.trim()
  let port = 5037
  if (raw) {
    port = Number.parseInt(raw, 10)
    if (!Number.isInteger(port) || port <= 0 || port > 65535) {
      throw new Error(`ANDROID_ADB_SERVER_PORT 非法: ${raw}`)
    }
  }
  return { host, port }
}

/** 请求帧：4 位十六进制长度 + UTF-8 内容（同样适用于 host 服务的长度前缀负载） */
export function encodeRequest(content: string): Buffer {
  const payload = Buffer.from(content, 'utf8')
  if (payload.length > 0xffff) throw new Error(`协议帧超长: ${content.slice(0, 64)}`)
  return Buffer.concat([Buffer.from(payload.length.toString(16).padStart(4, '0'), 'utf8'), payload])
}

function ioError(e: Error): Error {
  const wrapped = new Error(`adb server 连接错误: ${e.message}`)
  ;(wrapped as NodeJS.ErrnoException).code = (e as NodeJS.ErrnoException).code
  return wrapped
}

/**
 * 单条 adb server 连接。await 读取（状态帧/长度前缀负载）与事件式裸流（logcat）
 * 按用途互斥使用：短命令用 expectOkay/readPrefixedPayload/readToEnd，
 * 长流用 onData/onError/onClose。
 */
export class AdbConnection {
  private readonly socket: net.Socket
  private buffer = Buffer.alloc(0)
  private pending: {
    want: number
    resolve: (buf: Buffer) => void
    reject: (e: Error) => void
    timer: NodeJS.Timeout
  } | null = null
  private closed = false
  private failure: Error | null = null
  private dataCallback: ((text: string) => void) | null = null
  private errorCallback: ((e: Error) => void) | null = null
  private closeCallback: (() => void) | null = null
  private readonly decoder = new StringDecoder('utf8')

  private constructor(socket: net.Socket) {
    this.socket = socket
    socket.on('data', (chunk: Buffer) => {
      this.buffer = Buffer.concat([this.buffer, chunk])
      this.fillPending()
      this.flushData()
    })
    // 无监听的 'error' 事件会让进程崩溃，构造期必须挂上
    socket.on('error', e => {
      this.failure = e
      this.drainPending(ioError(e))
      if (this.errorCallback) this.errorCallback(e)
    })
    socket.on('close', () => {
      this.closed = true
      this.drainPending(new Error('adb server 连接已关闭'))
      if (this.closeCallback) this.closeCallback()
    })
  }

  static connect(endpoint: ServerEndpoint, timeoutMs: number): Promise<AdbConnection> {
    return new Promise((resolve, reject) => {
      const socket = net.connect({ host: endpoint.host, port: endpoint.port })
      const timer = setTimeout(() => {
        socket.destroy()
        reject(new Error(`连接 adb server 超时 (${endpoint.host}:${endpoint.port})`))
      }, timeoutMs)
      socket.once('connect', () => {
        clearTimeout(timer)
        resolve(new AdbConnection(socket))
      })
      socket.once('error', e => {
        clearTimeout(timer)
        socket.destroy()
        const err = e as NodeJS.ErrnoException
        const wrapped = new Error(
          err.code === 'ECONNREFUSED'
            ? `无法连接 adb server (${endpoint.host}:${endpoint.port})`
            : `连接 adb server 失败 (${endpoint.host}:${endpoint.port}): ${err.message}`,
        )
        ;(wrapped as NodeJS.ErrnoException).code = err.code
        reject(wrapped)
      })
    })
  }

  writeService(service: string): void {
    this.socket.write(encodeRequest(service))
  }

  /** 读取状态帧并要求 OKAY；FAIL 抛出 server 错误消息 */
  async expectOkay(timeoutMs: number): Promise<void> {
    const status = (await this.readExact(4, timeoutMs)).toString('utf8')
    if (status === 'OKAY') return
    if (status === 'FAIL') {
      const len = Number.parseInt((await this.readExact(4, timeoutMs)).toString('utf8'), 16)
      if (!Number.isInteger(len) || len < 0 || len > MAX_PAYLOAD_BYTES) {
        throw new Error('adb server FAIL 帧长度非法')
      }
      const message = (await this.readExact(len, timeoutMs)).toString('utf8')
      throw new Error(`adb 服务被拒绝: ${message}`)
    }
    this.destroy()
    throw new Error(`adb server 返回未知状态帧: ${status}`)
  }

  /** host 级服务负载：4 位 hex 长度前缀 + 数据 */
  async readPrefixedPayload(timeoutMs: number): Promise<string> {
    const len = Number.parseInt((await this.readExact(4, timeoutMs)).toString('utf8'), 16)
    if (!Number.isInteger(len) || len < 0 || len > MAX_PAYLOAD_BYTES) {
      throw new Error('adb server 数据长度前缀非法')
    }
    return (await this.readExact(len, timeoutMs)).toString('utf8')
  }

  /** 读取剩余全部数据直到连接关闭；超时视为命令未结束（对应子进程版 exec 超时） */
  readToEnd(timeoutMs: number): Promise<string> {
    return new Promise((resolve, reject) => {
      // 先取走等待 OKAY 期间残留的缓冲字节（OKAY 与 shell 输出可能同包到达）
      const chunks: Buffer[] = []
      if (this.buffer.length > 0) {
        chunks.push(this.buffer)
        this.buffer = Buffer.alloc(0)
      }
      let timedOut = false
      let settled = false
      const finish = () => {
        if (settled) return
        settled = true
        clearTimeout(timer)
        if (timedOut) reject(new Error('adb 执行超时'))
        else if (this.failure) reject(ioError(this.failure))
        else resolve(Buffer.concat(chunks).toString('utf8'))
      }
      if (this.closed) {
        // 连接已关闭：不会再有 close 事件，直接返回已有缓冲
        finish()
        return
      }
      const timer = setTimeout(() => {
        timedOut = true
        this.socket.destroy()
      }, timeoutMs)
      this.socket.on('data', (chunk: Buffer) => chunks.push(chunk))
      this.socket.on('close', finish)
    })
  }

  /** 订阅裸流（StringDecoder 保证多字节字符跨包安全） */
  onData(callback: (text: string) => void): void {
    this.dataCallback = callback
    // OKAY 握手与流数据可能同包到达：补发挂载前残留在缓冲区的流字节
    this.flushData()
  }

  onError(callback: (e: Error) => void): void {
    this.errorCallback = callback
  }

  /** 连接关闭（正常 EOF 或出错/销毁后都会触发；错误区分由 onError 负责） */
  onClose(callback: () => void): void {
    this.closeCallback = callback
  }

  destroy(): void {
    this.socket.destroy()
  }

  private fillPending(): void {
    const p = this.pending
    if (!p || this.buffer.length < p.want) return
    this.pending = null
    clearTimeout(p.timer)
    const out = this.buffer.subarray(0, p.want)
    this.buffer = this.buffer.subarray(p.want)
    p.resolve(out)
  }

  private drainPending(e: Error): void {
    const p = this.pending
    if (!p) return
    this.pending = null
    clearTimeout(p.timer)
    p.reject(e)
  }

  /** 把等待读取之外的缓冲字节交给流回调（无回调时暂存） */
  private flushData(): void {
    if (!this.dataCallback || this.buffer.length === 0) return
    const leftover = this.buffer
    this.buffer = Buffer.alloc(0)
    this.dataCallback(this.decoder.write(leftover))
  }

  private readExact(want: number, timeoutMs: number): Promise<Buffer> {
    if (this.failure) return Promise.reject(ioError(this.failure))
    if (this.closed) return Promise.reject(new Error('adb server 连接已关闭'))
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending = null
        this.socket.destroy()
        reject(new Error('adb server 响应超时'))
      }, timeoutMs)
      this.pending = { want, resolve, reject, timer }
      this.fillPending()
    })
  }
}
