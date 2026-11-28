/**
 * 内存日志仓库（自 Kotlin log/LogRepository.kt 移植）：
 * 批量合并高频写入（~150ms 一帧），环形上限防止内存膨胀。
 * 暂停时新日志暂存 pending，恢复后一次性并入，保证日志不丢失。
 */
import { LogEntry } from './LogEntry'

export interface CommitEvent {
  /** 本次新并入 entries 的条目（暂停恢复时含 pending 全部） */
  added: LogEntry[]
  /** 事件后的累计裁剪数（环形缓冲裁掉的头部条数） */
  trimmedCount: number
  /** 本地清空/设备切换等导致整表重置 */
  cleared: boolean
}

export type ChangeListener = (event: CommitEvent) => void

export class LogRepository {
  entries: LogEntry[] = []
  trimmedCount = 0
  paused = false

  private queue: LogEntry[][] = []
  private pending: LogEntry[] = []
  private running = false
  private readonly listeners = new Set<ChangeListener>()
  private wake: (() => void) | null = null

  constructor(
    private readonly maxEntries = 50_000,
    private readonly flushIntervalMs = 150,
  ) {}

  /** 订阅提交事件；返回取消订阅函数 */
  onChange(listener: ChangeListener): () => void {
    this.listeners.add(listener)
    return () => this.listeners.delete(listener)
  }

  start(): void {
    if (this.running) return
    this.running = true
    void this.flushLoop()
  }

  stop(): void {
    this.running = false
    this.wake?.()
  }

  add(entry: LogEntry): void {
    this.addAll([entry])
  }

  addAll(entries: readonly LogEntry[]): void {
    if (entries.length === 0) return
    this.queue.push([...entries])
    this.wake?.()
  }

  clear(): void {
    this.pending = []
    this.entries = []
    this.trimmedCount = 0
    this.emit({ added: [], trimmedCount: 0, cleared: true })
  }

  private async flushLoop(): Promise<void> {
    while (this.running) {
      await this.waitForData()
      if (!this.running) break

      const batch: LogEntry[] = []
      batch.push(...this.queue.shift()!)
      // 窗口期继续攒批（对应 Kotlin withTimeout(receive) 循环）
      await sleep(this.flushIntervalMs)
      if (!this.running) break
      while (this.queue.length > 0) batch.push(...this.queue.shift()!)

      if (this.paused) {
        this.pending.push(...batch)
      } else {
        // 先并入暂停期间缓冲的旧日志，再接当前批，保证时间线顺序
        const merged = [...this.pending, ...batch]
        this.pending = []
        this.commit(merged)
      }
    }
  }

  /** 仅 flusher 循环串行调用 */
  private commit(batch: LogEntry[]): void {
    const merged = this.entries.concat(batch)
    const excess = merged.length - this.maxEntries
    if (excess > 0) {
      this.trimmedCount += excess
      this.entries = merged.slice(excess)
    } else {
      this.entries = merged
    }
    this.emit({ added: batch, trimmedCount: this.trimmedCount, cleared: false })
  }

  private emit(event: CommitEvent): void {
    for (const listener of this.listeners) listener(event)
  }

  private waitForData(): Promise<void> {
    if (this.queue.length > 0) return Promise.resolve()
    return new Promise(resolve => {
      this.wake = () => {
        this.wake = null
        resolve()
      }
    })
  }
}

function sleep(ms: number): Promise<void> {
  return new Promise(resolve => setTimeout(resolve, ms))
}
