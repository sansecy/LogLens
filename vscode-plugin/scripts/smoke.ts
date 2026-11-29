/**
 * 无头冒烟验证（对应桌面版 --smoke）：走真实装配链（createAdbTransport 的
 * 协议直连→子进程回退），列出设备并截取若干条日志后退出。
 * 运行：npm run smoke（先 compile）；退出码 0=通过 2=无设备 3=未收到日志。
 */
import { AdbClient } from '../src/adb/AdbClient'
import { AdbProtocolClient } from '../src/adb/AdbProtocolClient'
import { createAdbTransport } from '../src/adb/createAdbTransport'

async function main(): Promise<number> {
  const adb = await createAdbTransport()
  console.log('[smoke] adb =', adb.adbExecutable)
  console.log('[smoke] 传输实现 =', adb instanceof AdbProtocolClient
    ? '协议直连（AdbProtocolClient）'
    : adb instanceof AdbClient ? '子进程（AdbClient）' : adb.constructor.name)

  const devices = await adb.listDevices()
  console.log(`[smoke] 发现设备 ${devices.length} 台`)
  for (const d of devices) {
    console.log(`[smoke] - ${d.model || d.serial} state=${d.state}${d.isWifi ? ' (wifi)' : ''}`)
  }
  if (devices.length === 0) {
    console.log('[smoke] FAIL: 无已连接设备')
    return 2
  }

  const serial = devices.find(d => d.state === 'device')?.serial ?? devices[0].serial
  const processes = await adb.listProcesses(serial)
  console.log(`[smoke] 进程 ${processes.length} 个`)

  const entries = await new Promise<string[]>((resolve, reject) => {
    const collected: string[] = []
    const timer = setTimeout(() => finish(null), 15_000)
    const cancel = adb.streamLogcat(serial, null, {
      onEntry: e => {
        collected.push(`${e.level} ${e.tag}: ${e.message.slice(0, 90)}`)
        if (collected.length >= 25) finish(null)
      },
      onEnd: error => finish(error),
    })
    function finish(error: string | null): void {
      clearTimeout(timer)
      cancel()
      if (error && collected.length === 0) reject(new Error(error))
      else resolve(collected)
    }
  })

  console.log(`[smoke] 收到日志 ${entries.length} 条`)
  for (const line of entries.slice(0, 10)) console.log(`[smoke] | ${line}`)
  if (entries.length === 0) {
    console.log('[smoke] FAIL: 未收到日志')
    return 3
  }
  console.log('[smoke] PASS')
  return 0
}

main()
  .then(code => process.exit(code))
  .catch(e => {
    console.error('[smoke] FAIL:', e instanceof Error ? e.message : e)
    process.exit(1)
  })
