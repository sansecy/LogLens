import { describe, expect, it } from 'vitest'
import { createEntry, LogLevel, type LogEntry } from '../core/LogEntry'
import { applyFilter, parseQuery, tokenize } from '../core/LogFilter'

function entry(init: Partial<LogEntry> = {}): LogEntry {
  return createEntry({
    timeText: '01-01 00:00:00.000',
    timeMillis: 0,
    pid: 100,
    tid: 100,
    level: LogLevel.INFO,
    tag: 'MyTag',
    message: 'hello world',
    isContinuation: false,
    ...init,
  })
}

const allLevels = new Set(Object.values(LogLevel))

function continuation(message: string, level: LogLevel = LogLevel.ERROR): LogEntry {
  return entry({ message, level, isContinuation: true })
}

function validMatcher(query: string, regexMode = false): (e: LogEntry) => boolean {
  const r = parseQuery(query, regexMode)
  if (r.kind !== 'valid') throw new Error(`应为 valid: ${query} → ${r.message}`)
  return r.matcher
}

describe('LogFilter.parse', () => {
  it('空查询匹配所有条目', () => {
    const r = parseQuery('', false)
    expect(r.kind).toBe('valid')
    if (r.kind === 'valid') expect(r.matcher(entry({ tag: 'X', message: 'Y' }))).toBe(true)
  })

  it('纯文本大小写不敏感匹配 tag 或 message', () => {
    expect(validMatcher('mytag')(entry({ tag: 'MyTag' }))).toBe(true)
    expect(validMatcher('HELLO')(entry({ message: 'say hello world' }))).toBe(true)
    expect(validMatcher('HELLO')(entry({ message: 'nothing' }))).toBe(false)
  })

  it('tag 键值过滤', () => {
    const m = validMatcher('tag:my')
    expect(m(entry({ tag: 'MyTag' }))).toBe(true)
    expect(m(entry({ tag: 'Other', message: 'my is in msg' }))).toBe(false)
  })

  it('msg 键值过滤只匹配消息', () => {
    const m = validMatcher('msg:hello')
    expect(m(entry({ message: 'hello' }))).toBe(true)
    expect(m(entry({ tag: 'hello', message: 'none' }))).toBe(false)
  })

  it('pid 过滤并放行续行', () => {
    const m = validMatcher('pid:100')
    expect(m(entry({ pid: 100 }))).toBe(true)
    expect(m(entry({ pid: 200 }))).toBe(false)
    expect(m(entry({ pid: 200, isContinuation: true }))).toBe(true)
  })

  it('排除前缀取反', () => {
    const m = validMatcher('-tag:skip')
    expect(m(entry({ tag: 'Keep' }))).toBe(true)
    expect(m(entry({ tag: 'skipme' }))).toBe(false)
  })

  it('多条件 AND 组合', () => {
    const m = validMatcher('tag:my -msg:bad')
    expect(m(entry({ tag: 'MyTag', message: 'good' }))).toBe(true)
    expect(m(entry({ tag: 'MyTag', message: 'this is bad' }))).toBe(false)
    expect(m(entry({ tag: 'Other', message: 'good' }))).toBe(false)
  })

  it('引号包裹含空格文本', () => {
    expect(tokenize('"fatal exception"')).toEqual(['fatal exception'])
    expect(tokenize('tag:a "fatal exception" -msg:x')).toEqual(['tag:a', 'fatal exception', '-msg:x'])
    const m = validMatcher('"hello world"')
    expect(m(entry({ message: 'say hello world now' }))).toBe(true)
    expect(m(entry({ message: 'hello only' }))).toBe(false)
  })

  it('正则模式', () => {
    const m = validMatcher('tag:^My.*$ msg:hel+o', true)
    expect(m(entry({ tag: 'MyApp', message: 'hello' }))).toBe(true)
    expect(m(entry({ tag: 'YourApp', message: 'hello' }))).toBe(false)
    expect(m(entry({ tag: 'MyApp', message: 'heyo' }))).toBe(false)
  })

  it('非法正则返回 Invalid', () => {
    const r = parseQuery('tag:[unclosed', true)
    expect(r.kind).toBe('invalid')
  })

  it('非法键返回 Invalid', () => {
    expect(parseQuery('bogus:value', false).kind).toBe('invalid')
  })

  it('空值键返回 Invalid', () => {
    expect(parseQuery('tag:', false).kind).toBe('invalid')
  })
})

describe('LogFilter.applyFilter（块级过滤，多行消息不截断）', () => {
  it('续行命中则整块显示', () => {
    const parent = entry({ tag: 'Crash', message: 'FATAL EXCEPTION', level: LogLevel.ERROR })
    const cont1 = continuation('java.net.SocketTimeoutException: timeout')
    const cont2 = continuation('at com.app.Main.run')
    const other = entry({ tag: 'Other', message: 'nothing' })
    const out = applyFilter([parent, cont1, cont2, other], validMatcher('msg:socket'), allLevels)
    expect(out).toEqual([parent, cont1, cont2])
  })

  it('主行命中则不截断续行', () => {
    const parent = entry({ tag: 'Crash', message: 'FATAL EXCEPTION', level: LogLevel.ERROR })
    const cont = continuation('at foo.bar')
    const out = applyFilter([parent, cont], validMatcher('tag:Crash'), allLevels)
    expect(out).toEqual([parent, cont])
  })

  it('整块不命中则整体消失', () => {
    const parent = entry({ tag: 'Crash', message: 'FATAL EXCEPTION', level: LogLevel.ERROR })
    const cont = continuation('at foo.bar')
    const hit = entry({ tag: 'Net', message: 'socket closed' })
    const out = applyFilter([parent, cont, hit], validMatcher('tag:Net'), allLevels)
    expect(out).toEqual([hit])
  })

  it('级别按主条目判断', () => {
    const parent = entry({ tag: 'Crash', message: 'boom', level: LogLevel.WARN })
    const cont = continuation('stack line', LogLevel.WARN)
    const out = applyFilter(
      [parent, cont], validMatcher('msg:boom'),
      new Set([LogLevel.ERROR, LogLevel.FATAL]),
    )
    expect(out).toHaveLength(0)
  })

  it('空查询仅按级别过滤', () => {
    const keep = entry({ tag: 'A', message: 'x', level: LogLevel.WARN })
    const drop = entry({ tag: 'B', message: 'y', level: LogLevel.VERBOSE })
    const out = applyFilter([drop, keep], null, new Set([LogLevel.WARN]))
    expect(out).toEqual([keep])
  })

  it('孤儿续行独立匹配', () => {
    // 环形缓冲裁剪掉主条目后，续行成为孤儿，按独立条目匹配
    const orphan = continuation('SocketTimeoutException: timeout')
    const miss = continuation('at foo')
    const out = applyFilter([orphan, miss], validMatcher('msg:socket'), allLevels)
    expect(out).toEqual([orphan])
  })

  it('相邻两个多行块互不串扰', () => {
    const p1 = entry({ tag: 'A', message: 'first', level: LogLevel.ERROR })
    const c1 = continuation('keep1')
    const p2 = entry({ tag: 'B', message: 'second', level: LogLevel.ERROR })
    const c2 = continuation('keep2')
    const out = applyFilter([p1, c1, p2, c2], validMatcher('msg:first'), allLevels)
    expect(out).toEqual([p1, c1])
  })
})
