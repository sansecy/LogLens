/**
 * 传输层装配（对应桌面版 Main.kt 的回退链）：默认协议直连；本机缺少 adb
 * 或 adb server 启动失败时回退到子进程实现。
 */
import { AdbClient } from './AdbClient'
import { AdbProtocolClient } from './AdbProtocolClient'
import { AdbTransport } from './AdbTransport'

export async function createAdbTransport(adbPathOverride?: string): Promise<AdbTransport> {
  const protocol = new AdbProtocolClient({ adbPath: adbPathOverride })
  try {
    await protocol.probe()
    return protocol
  } catch (e) {
    console.warn(`[LogLens] adblib 初始化失败，回退 adb 子进程: ${(e as Error).message}`)
    protocol.dispose()
    return new AdbClient(adbPathOverride)
  }
}
