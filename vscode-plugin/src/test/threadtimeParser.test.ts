import { describe, expect, it } from 'vitest'
import { LogLevel } from '../core/LogEntry'
import { parseThreadtimeLine } from '../core/ThreadtimeParser'

/** 用本地时区把某年月日 0 点转成 Date，模拟"当前日期" */
function dateAt(year: number, month: number, day: number): Date {
  return new Date(year, month - 1, day)
}

function epochYear(millis: number | null): number | null {
  if (millis === null) return null
  return new Date(millis).getFullYear()
}

describe('ThreadtimeParser', () => {
  it('解析标准 threadtime 行', () => {
    const now = dateAt(2026, 4, 10)
    const entry = parseThreadtimeLine('03-27 10:15:22.123  1234  5678 D MyTag   : hello world', null, now)
    expect(entry).not.toBeNull()
    expect(entry!.timeText).toBe('2026-03-27 10:15:22.123')
    expect(entry!.pid).toBe(1234)
    expect(entry!.tid).toBe(5678)
    expect(entry!.level).toBe(LogLevel.DEBUG)
    expect(entry!.tag).toBe('MyTag')
    expect(entry!.message).toBe('hello world')
    expect(entry!.isContinuation).toBe(false)
    expect(entry!.timeMillis).not.toBeNull()
  })

  it('解析各级别字符', () => {
    const cases: Array<[string, LogLevel]> = [
      ['V', LogLevel.VERBOSE],
      ['D', LogLevel.DEBUG],
      ['I', LogLevel.INFO],
      ['W', LogLevel.WARN],
      ['E', LogLevel.ERROR],
      ['F', LogLevel.FATAL],
    ]
    for (const [c, expected] of cases) {
      const entry = parseThreadtimeLine(`01-01 00:00:00.000     1     1 ${c} T   : m`)
      expect(entry, `级别 ${c} 应解析成功`).not.toBeNull()
      expect(entry!.level).toBe(expected)
    }
  })

  it('tag 中包含空格时按第一个冒号分隔', () => {
    const entry = parseThreadtimeLine('03-27 10:15:22.123    42     7 I My App.Tag : with: colon in msg')
    expect(entry).not.toBeNull()
    expect(entry!.tag).toBe('My App.Tag')
    expect(entry!.message).toBe('with: colon in msg')
  })

  it('续行继承上一条级别', () => {
    const entry = parseThreadtimeLine('    at com.example.Foo.bar(Foo.kt:10)', LogLevel.ERROR)
    expect(entry).not.toBeNull()
    expect(entry!.isContinuation).toBe(true)
    expect(entry!.level).toBe(LogLevel.ERROR)
    expect(entry!.message).toBe('    at com.example.Foo.bar(Foo.kt:10)')
  })

  it('无前一条时续行默认 INFO', () => {
    const entry = parseThreadtimeLine('plain text line')
    expect(entry).not.toBeNull()
    expect(entry!.isContinuation).toBe(true)
    expect(entry!.level).toBe(LogLevel.INFO)
  })

  it('缓冲区分隔行返回 null', () => {
    expect(parseThreadtimeLine('--------- beginning of main')).toBeNull()
    expect(parseThreadtimeLine('--------- switch to main')).toBeNull()
  })

  it('空行返回 null', () => {
    expect(parseThreadtimeLine('')).toBeNull()
    expect(parseThreadtimeLine('   ')).toBeNull()
  })

  it('FATAL EXCEPTION 消息可被识别', () => {
    const entry = parseThreadtimeLine('03-27 10:15:22.123  1234  1234 E AndroidRuntime: FATAL EXCEPTION: main')
    expect(entry).not.toBeNull()
    expect(entry!.message.includes('FATAL EXCEPTION')).toBe(true)
    expect(entry!.tag).toBe('AndroidRuntime')
  })

  it('跨年时回退到上一年（1 月看到 12-31）', () => {
    const jan3 = dateAt(2026, 1, 3)
    const entry = parseThreadtimeLine('12-31 23:59:00.000    10    10 I T : m', null, jan3)
    expect(entry).not.toBeNull()
    expect(epochYear(entry!.timeMillis)).toBe(2025)
  })

  it('年内旧日期不回退（12 月看到 01-05）', () => {
    const dec15 = dateAt(2026, 12, 15)
    const entry = parseThreadtimeLine('01-05 08:00:00.000    10    10 I T : m', null, dec15)
    expect(entry).not.toBeNull()
    expect(epochYear(entry!.timeMillis)).toBe(2026)
  })

  it('同月未来日回退到上一年（3 月 10 日看到 03-20）', () => {
    const mar10 = dateAt(2026, 3, 10)
    const entry = parseThreadtimeLine('03-20 10:00:00.000    10    10 I T : m', null, mar10)
    expect(entry).not.toBeNull()
    expect(epochYear(entry!.timeMillis)).toBe(2025)
  })

  it('上月昨日日期保留当年（4 月 1 日看到 03-31）', () => {
    const apr1 = dateAt(2026, 4, 1)
    const entry = parseThreadtimeLine('03-31 10:00:00.000    10    10 I T : m', null, apr1)
    expect(entry).not.toBeNull()
    expect(epochYear(entry!.timeMillis)).toBe(2026)
  })
})
