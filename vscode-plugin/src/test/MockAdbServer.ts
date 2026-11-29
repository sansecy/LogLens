/**
 * 测试用 mock adb server：实现 client→server 文本协议的服务端一侧，
 * 逐连接解析请求帧（4 位 hex 长度 + 服务名）并交给用例的 handler 回放响应。
 */
import * as net from 'node:net'
import { encodeRequest } from '../adb/AdbProtocol'

export interface MockReply {
  /** 状态帧 OKAY */
  okay(): void
  /** 状态帧 FAIL + 4 位 hex 长度错误消息 */
  fail(message: string): void
  /** host 级负载：自动加 4 位 hex 长度前缀（协议实测行为） */
  data(text: string): void
  /** 设备级裸流（无帧，shell 服务行为） */
  raw(text: string): void
  /** 写原始字节（用于构造分包/半帧等异常时序） */
  write(chunk: Buffer): void
  /** 关闭连接 */
  end(): void
}

export class MockAdbServer {
  /** listen() 后生效的监听端口 */
  port = 0
  /** 按到达顺序记录的服务名 */
  readonly requests: string[] = []
  /** 连接被对端关闭的次数（验证客户端取消行为） */
  closedConnections = 0

  private readonly server: net.Server

  constructor(handler: (service: string, reply: MockReply) => void) {
    this.server = net.createServer(socket => {
      let buffer = Buffer.alloc(0)
      socket.on('data', (chunk: Buffer) => {
        buffer = Buffer.concat([buffer, chunk])
        while (buffer.length >= 4) {
          const len = Number.parseInt(buffer.subarray(0, 4).toString('utf8'), 16)
          if (!Number.isInteger(len) || buffer.length < 4 + len) break
          const service = buffer.subarray(4, 4 + len).toString('utf8')
          buffer = buffer.subarray(4 + len)
          this.requests.push(service)
          handler(service, this.replyFor(socket))
        }
      })
      socket.on('close', () => {
        this.closedConnections++
      })
      socket.on('error', () => {
        // 客户端取消导致的 ECONNRESET/EPIPE，属预期
      })
    })
    this.port = 0
  }

  async listen(): Promise<void> {
    await new Promise<void>((resolve, reject) => {
      this.server.once('error', reject)
      this.server.listen(0, '127.0.0.1', () => resolve())
    })
    const address = this.server.address()
    if (address === null || typeof address === 'string') {
      throw new Error('mock server 监听失败')
    }
    this.port = address.port
  }

  async close(): Promise<void> {
    await new Promise<void>(resolve => this.server.close(() => resolve()))
  }

  private replyFor(socket: net.Socket): MockReply {
    return {
      okay: () => socket.write('OKAY'),
      fail: message => socket.write(Buffer.concat([Buffer.from('FAIL', 'utf8'), encodeRequest(message)])),
      data: text => socket.write(encodeRequest(text)),
      raw: text => socket.write(Buffer.from(text, 'utf8')),
      write: chunk => socket.write(chunk),
      end: () => socket.end(),
    }
  }
}
