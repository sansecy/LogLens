import { describe, expect, it, vi } from 'vitest'
import { createEntry, LogLevel, type LogEntry } from '../core/LogEntry'
import { LogRepository } from '../core/LogRepository'

function entry(i: number): LogEntry {
  return createEntry({
    timeText: '01-01 00:00:00.000',
    timeMillis: 0,
    pid: i,
    tid: i,
    level: LogLevel.INFO,
    tag: 'T',
    message: `m${i}`,
    isContinuation: false,
  })
}

/** 轮询等待仓库达到目标条数（批量 flush 是异步的） */
async function waitUntil(predicate: () => boolean, timeoutMs = 2000): Promise<void> {
  await vi.waitFor(() => {
    if (!predicate()) throw new Error('condition not met')
  }, { timeout: timeoutMs, interval: 10 })
}

describe('LogRepository', () => {
  it('超过上限时裁剪头部并累加计数', async () => {
    const repo = new LogRepository(10, 20)
    repo.start()
    try {
      repo.addAll(Array.from({ length: 25 }, (_, i) => entry(i + 1)))
      await waitUntil(() => repo.entries.length === 10)

      expect(repo.entries).toHaveLength(10)
      expect(repo.trimmedCount).toBe(15)
      // 头部 15 条（m1..m15）被裁剪，剩余 m16..m25
      expect(repo.entries[0].message).toBe('m16')
      expect(repo.entries[repo.entries.length - 1].message).toBe('m25')
    } finally {
      repo.stop()
    }
  })

  it('clear 重置条目与裁剪计数', async () => {
    const repo = new LogRepository(10, 20)
    repo.start()
    try {
      repo.addAll(Array.from({ length: 25 }, (_, i) => entry(i + 1)))
      await waitUntil(() => repo.entries.length === 10)
      expect(repo.trimmedCount).toBe(15)

      repo.clear()
      expect(repo.entries).toHaveLength(0)
      expect(repo.trimmedCount).toBe(0)
    } finally {
      repo.stop()
    }
  })

  it('暂停时缓冲不丢失且恢复后按时间线并入', async () => {
    const repo = new LogRepository(1000, 20)
    repo.start()
    try {
      repo.paused = true
      repo.addAll(Array.from({ length: 5 }, (_, i) => entry(i + 1)))
      await new Promise(resolve => setTimeout(resolve, 200))
      expect(repo.entries).toHaveLength(0)

      repo.paused = false
      repo.addAll(Array.from({ length: 3 }, (_, i) => entry(i + 6)))
      await waitUntil(() => repo.entries.length === 8)
      expect(repo.entries[0].message).toBe('m1')
    } finally {
      repo.stop()
    }
  })

  it('批量合并：窗口期内的多条 add 合为一次提交', async () => {
    const repo = new LogRepository(1000, 40)
    const commits: number[] = []
    repo.onChange(e => commits.push(e.added.length))
    repo.start()
    try {
      repo.add(entry(1))
      repo.add(entry(2))
      repo.add(entry(3))
      await waitUntil(() => repo.entries.length === 3)
      expect(commits).toEqual([3])
    } finally {
      repo.stop()
    }
  })
})
