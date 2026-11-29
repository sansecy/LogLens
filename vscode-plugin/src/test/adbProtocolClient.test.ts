/**
 * AdbProtocolClient 单测：用 MockAdbServer 扮演 adb server 一侧，
 * 按本机实测协议逐环节验证（帧编码、OKAY/FAIL、长度前缀负载、
 * transport+shell 两段式、裸流解析、取消、连接拒绝时的 server 拉起）。
 */
import { describe, expect, it, vi } from 'vitest'
import * as net from 'node:net'
import * as fs from 'node:fs'
import * as os from 'node:os'
import * as path from 'node:path'
import { AdbConnection, encodeRequest, resolveServerEndpoint } from '../adb/AdbProtocol'
import { AdbProtocolClient } from '../adb/AdbProtocolClient'
import { AdbClient } from '../adb/AdbClient'
import { createAdbTransport } from '../adb/createAdbTransport'
import { LogEntry, LogLevel } from '../core/LogEntry'
import { MockAdbServer, MockReply } from './MockAdbServer'

/** 协议实测格式：无 "List of devices attached" 表头，设备行之间 \n 分隔 */
const DEVICES_PAYLOAD = [
  'emulator-5554          device product:sdk_google_phone_arm64 model:Android_SDK_built_for_arm64 device:generic_arm64 transport_id:3',
  '192.168.1.5:5555       device product:redfin model:Pixel_5',
  'emulator-5556          offline',
].join('\n') + '\n'

const LINE_D = '03-27 10:15:22.123  1234  5678 D MyTag   : hello'
const LINE_W = '03-27 10:15:22.500  1234  5678 W MyTag   : warn'

async function startMock(handler: (service: string, reply: MockReply) => void): Promise<MockAdbServer> {
  const server = new MockAdbServer(handler)
  await server.listen()
  return server
}

async function withClient(
  handler: (service: string, reply: MockReply) => void,
  run: (client: AdbProtocolClient, server: MockAdbServer) => Promise<void>,
): Promise<void> {
  const server = await startMock(handler)
  const client = new AdbProtocolClient({ serverPort: server.port })
  try {
    await run(client, server)
  } finally {
    client.dispose()
    await server.close()
  }
}

/** 取一个刚释放的空闲端口（连接拒绝用例；存在微小竞争，测试可接受） */
async function getFreePort(): Promise<number> {
  return await new Promise((resolve, reject) => {
    const s = net.createServer()
    s.once('error', reject)
    s.listen(0, '127.0.0.1', () => {
      const address = s.address()
      const port = typeof address === 'object' && address !== null ? address.port : 0
      s.close(() => resolve(port))
    })
  })
}

/** 生成退出码可控的假 adb 脚本（仅 posix）；sideEffectFile 在被调用时 touch */
function makeFakeAdb(exitCode: number, sideEffectFile?: string): string {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'loglens-fake-adb-'))
  const file = path.join(dir, 'adb')
  const body = sideEffectFile ? `touch ${JSON.stringify(sideEffectFile)}\n` : ''
  fs.writeFileSync(file, `#!/bin/sh\n${body}exit ${exitCode}\n`, { mode: 0o755 })
  return file
}

describe('AdbProtocol 帧编码与端点解析', () => {
  it('encodeRequest 生成 4 位 hex 长度前缀', () => {
    expect(encodeRequest('host:devices-l').toString('utf8')).toBe('000ehost:devices-l')
    expect(encodeRequest('shell:echo hi').toString('utf8')).toBe('000dshell:echo hi')
  })

  it('resolveServerEndpoint 默认 127.0.0.1:5037', () => {
    expect(resolveServerEndpoint({})).toEqual({ host: '127.0.0.1', port: 5037 })
  })

  it('resolveServerEndpoint 读环境变量并 trim', () => {
    expect(resolveServerEndpoint({
      ANDROID_ADB_SERVER_ADDRESS: ' 10.0.0.5 ',
      ANDROID_ADB_SERVER_PORT: '5555',
    })).toEqual({ host: '10.0.0.5', port: 5555 })
  })

  it('resolveServerEndpoint 非法端口抛错', () => {
    expect(() => resolveServerEndpoint({ ANDROID_ADB_SERVER_PORT: 'not-a-port' })).toThrow()
    expect(() => resolveServerEndpoint({ ANDROID_ADB_SERVER_PORT: '99999' })).toThrow()
    expect(() => resolveServerEndpoint({ ANDROID_ADB_SERVER_PORT: '0' })).toThrow()
  })
})

describe('AdbProtocolClient', () => {
  it('probe 走 host:version 并消费长度前缀负载', async () => {
    await withClient((service, reply) => {
      if (service === 'host:version') {
        reply.okay()
        reply.data('00040007') // 4 位 hex 长度 + 版本 "0007"
        reply.end()
      }
    }, async (client, server) => {
      await expect(client.probe()).resolves.toBeUndefined()
      expect(server.requests).toEqual(['host:version'])
    })
  })

  it('listDevices 解析 devices-l 负载（含 wifi/offline 行）', async () => {
    await withClient((service, reply) => {
      if (service === 'host:devices-l') {
        reply.okay()
        reply.data(DEVICES_PAYLOAD)
        reply.end()
      }
    }, async (client, server) => {
      expect(await client.listDevices()).toEqual([
        { serial: 'emulator-5554', state: 'device', model: 'Android SDK built for arm64', isWifi: false },
        { serial: '192.168.1.5:5555', state: 'device', model: 'Pixel 5', isWifi: true },
        { serial: 'emulator-5556', state: 'offline', model: '', isWifi: false },
      ])
      expect(server.requests).toEqual(['host:devices-l'])
    })
  })

  it('readPrefixedPayload 容忍分包到达', async () => {
    await withClient((service, reply) => {
      if (service === 'host:devices-l') {
        reply.okay()
        const frame = encodeRequest(DEVICES_PAYLOAD)
        const half = Math.floor(frame.length / 2)
        reply.write(frame.subarray(0, half))
        setTimeout(() => {
          reply.write(frame.subarray(half))
          reply.end()
        }, 10)
      }
    }, async client => {
      expect(await client.listDevices()).toHaveLength(3)
    })
  })

  it('pidOf 走 transport + shell 两段请求', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:emu-1') {
        reply.okay()
      } else if (service === 'shell:pidof -s my.app') {
        reply.okay()
        reply.raw('  4242\n')
        reply.end()
      }
    }, async (client, server) => {
      await expect(client.pidOf('emu-1', 'my.app')).resolves.toBe(4242)
      expect(server.requests).toEqual(['host:transport:emu-1', 'shell:pidof -s my.app'])
    })
  })

  it('pidOf 无进程返回 null', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:emu-1') {
        reply.okay()
      } else if (service === 'shell:pidof -s gone') {
        reply.okay()
        reply.end()
      }
    }, async client => {
      await expect(client.pidOf('emu-1', 'gone')).resolves.toBeNull()
    })
  })

  it('listProcesses 解析 ps 输出', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:emu-1') {
        reply.okay()
      } else if (service === 'shell:ps') {
        reply.okay()
        reply.raw('PID NAME\n  1 init\n  4242 my.app\n')
        reply.end()
      }
    }, async (client, server) => {
      expect(await client.listProcesses('emu-1')).toEqual([
        { pid: 1, name: 'init' },
        { pid: 4242, name: 'my.app' },
      ])
      expect(server.requests).toEqual(['host:transport:emu-1', 'shell:ps'])
    })
  })

  it('clearLogcat 发送 logcat -c', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:emu-1') {
        reply.okay()
      } else if (service === 'shell:logcat -c') {
        reply.okay()
        reply.end()
      }
    }, async (client, server) => {
      await expect(client.clearLogcat('emu-1')).resolves.toBeUndefined()
      expect(server.requests).toEqual(['host:transport:emu-1', 'shell:logcat -c'])
    })
  })

  it('transport 失败抛出 server 错误消息', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:nope') reply.fail("device 'nope' not found")
    }, async client => {
      await expect(client.pidOf('nope', 'x')).rejects.toThrow("device 'nope' not found")
    })
  })

  it('streamLogcat 解析 threadtime 流（CRLF 与行跨包切分）', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:emu-1') {
        reply.okay()
      } else if (service === 'shell:logcat -v threadtime') {
        reply.okay()
        // 行在包边界被切开且带 \r\n
        reply.write(Buffer.from(`${LINE_D.slice(0, 20)}`, 'utf8'))
        reply.write(Buffer.from(`${LINE_D.slice(20)}\r\n${LINE_W}\r\n`, 'utf8'))
        reply.end()
      }
    }, async client => {
      const entries: LogEntry[] = []
      const ended = new Promise<string | null>(resolve => {
        client.streamLogcat('emu-1', null, {
          onEntry: e => entries.push(e),
          onEnd: err => resolve(err),
        })
      })
      expect(await ended).toBeNull()
      expect(entries).toHaveLength(2)
      expect(entries[0].level).toBe(LogLevel.DEBUG)
      expect(entries[0].message).toBe('hello')
      expect(entries[0].tag).toBe('MyTag')
      expect(entries[1].level).toBe(LogLevel.WARN)
    })
  })

  it('streamLogcat 带 pid 时命令含 --pid', async () => {
    await withClient((service, reply) => {
      if (service === 'host:transport:emu-1') {
        reply.okay()
      } else if (service === 'shell:logcat -v threadtime --pid=4242') {
        reply.okay()
        reply.raw(`${LINE_D}\r\n`)
        reply.end()
      }
    }, async client => {
      const entries: LogEntry[] = []
      const ended = new Promise<string | null>(resolve => {
        client.streamLogcat('emu-1', 4242, { onEntry: e => entries.push(e), onEnd: err => resolve(err) })
      })
      expect(await ended).toBeNull()
      expect(entries).toHaveLength(1)
    })
  })

  it('streamLogcat 取消后不再回调且不触发 onEnd', async () => {
    let reply: MockReply | null = null
    await withClient((service, r) => {
      if (service === 'host:transport:emu-1') {
        r.okay()
      } else if (service === 'shell:logcat -v threadtime') {
        reply = r
        r.okay()
        r.raw(`${LINE_D}\r\n`)
        // 不 end：连接保持打开，等待客户端取消销毁
      }
    }, async (client, server) => {
      const entries: LogEntry[] = []
      let endCalls = 0
      const cancel = client.streamLogcat('emu-1', null, {
        onEntry: e => entries.push(e),
        onEnd: () => endCalls++,
      })
      await vi.waitFor(() => expect(entries).toHaveLength(1))
      cancel()
      await vi.waitFor(() => expect(server.closedConnections).toBe(1))

      // 取消后 mock 再写数据也不应触发任何回调
      reply!.raw(`${LINE_W}\r\n`)
      await new Promise(resolve => setTimeout(resolve, 20))
      expect(entries).toHaveLength(1)
      expect(endCalls).toBe(0)
    })
  })

  it('serverPort 选项优先于环境变量', async () => {
    vi.stubEnv('ANDROID_ADB_SERVER_PORT', '59999')
    try {
      await withClient((service, reply) => {
        if (service === 'host:version') {
          reply.okay()
          reply.data('00040007')
          reply.end()
        }
      }, async (client, server) => {
        // 环境变量指向 59999，若未按选项优先会连接失败
        await expect(client.probe()).resolves.toBeUndefined()
        expect(server.requests).toEqual(['host:version'])
      })
    } finally {
      vi.unstubAllEnvs()
    }
  })
})

describe('AdbProtocolClient 连接拒绝与 server 拉起', () => {
  it.skipIf(process.platform === 'win32')('连接被拒时调用 adb start-server 后重试', async () => {
    const marker = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'loglens-adb-mk-')), 'started')
    const fakeAdb = makeFakeAdb(0, marker)
    const deadPort = await getFreePort()
    const client = new AdbProtocolClient({ serverPort: deadPort, adbPath: fakeAdb })
    try {
      // 假 adb 退出码 0（拉起成功），重试仍被拒 → 最终抛连接错误
      await expect(client.probe()).rejects.toThrow('无法连接 adb server')
      expect(fs.existsSync(marker)).toBe(true)
    } finally {
      client.dispose()
    }
  })

  it.skipIf(process.platform === 'win32')('start-server 失败时抛出失败原因', async () => {
    const fakeAdb = makeFakeAdb(3)
    const deadPort = await getFreePort()
    const client = new AdbProtocolClient({ serverPort: deadPort, adbPath: fakeAdb })
    try {
      await expect(client.probe()).rejects.toThrow('adb start-server 失败')
    } finally {
      client.dispose()
    }
  })
})

describe('createAdbTransport 装配回退链', () => {
  it('探测成功返回协议直连实现', async () => {
    const server = await startMock((service, reply) => {
      if (service === 'host:version') {
        reply.okay()
        reply.data('00040007')
        reply.end()
      }
    })
    // 工厂从环境变量取端点：指向 mock，避免连到本机真实 adb server
    vi.stubEnv('ANDROID_ADB_SERVER_PORT', String(server.port))
    let transport: Awaited<ReturnType<typeof createAdbTransport>> | null = null
    try {
      transport = await createAdbTransport()
      expect(transport).toBeInstanceOf(AdbProtocolClient)
      expect(server.requests).toEqual(['host:version'])
    } finally {
      vi.unstubAllEnvs()
      transport?.dispose()
      await server.close()
    }
  })

  it.skipIf(process.platform === 'win32')('探测失败回退子进程实现', async () => {
    const fakeAdb = makeFakeAdb(0) // start-server 拉起成功，但端口仍无 server → 重试被拒 → 回退
    const deadPort = await getFreePort()
    vi.stubEnv('ANDROID_ADB_SERVER_PORT', String(deadPort))
    try {
      const transport = await createAdbTransport(fakeAdb)
      expect(transport).toBeInstanceOf(AdbClient)
      transport.dispose()
    } finally {
      vi.unstubAllEnvs()
    }
  })
})

describe('AdbConnection', () => {
  it('expectOkay + readPrefixedPayload 消费完整负载', async () => {
    const server = await startMock((service, reply) => {
      if (service === 'host:devices-l') {
        reply.okay()
        reply.data(DEVICES_PAYLOAD)
        reply.end()
      }
    })
    const conn = await AdbConnection.connect({ host: '127.0.0.1', port: server.port }, 5_000)
    try {
      conn.writeService('host:devices-l')
      await conn.expectOkay(5_000)
      await expect(conn.readPrefixedPayload(5_000)).resolves.toBe(DEVICES_PAYLOAD)
    } finally {
      conn.destroy()
      await server.close()
    }
  })
})
