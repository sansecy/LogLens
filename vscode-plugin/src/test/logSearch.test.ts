import { describe, expect, it } from 'vitest'
import { entryMatches, findMatchedIndices, matchRanges } from '../core/LogSearch'
import { LogLevel, type LogEntry } from '../core/LogEntry'

function entry(init: Partial<LogEntry> = {}): LogEntry {
  return {
    id: 1,
    timeText: '01-01 00:00:00.000',
    timeMillis: 0,
    pid: 100,
    tid: 100,
    level: LogLevel.INFO,
    tag: 'MyTag',
    message: 'hello world',
    isContinuation: false,
    ...init,
  }
}

describe('matchRanges', () => {
  it('大小写不敏感命中', () => {
    expect(matchRanges('Hello World', 'world')).toEqual([{ start: 6, end: 11 }])
    expect(matchRanges('ABC', 'abc')).toEqual([{ start: 0, end: 3 }])
  })

  it('多命中区间按顺序返回', () => {
    expect(matchRanges('ab ab ab', 'ab')).toEqual([
      { start: 0, end: 2 },
      { start: 3, end: 5 },
      { start: 6, end: 8 },
    ])
  })

  it('空词返回空', () => {
    expect(matchRanges('hello', '')).toEqual([])
    expect(matchRanges('', 'x')).toEqual([])
  })

  it('无命中返回空', () => {
    expect(matchRanges('hello', 'xyz')).toEqual([])
  })
})

describe('entryMatches', () => {
  it('tag 命中', () => {
    expect(entryMatches(entry({ tag: 'MyTag' }), 'mytag')).toBe(true)
  })

  it('message 命中', () => {
    expect(entryMatches(entry({ message: 'say Hello' }), 'hello')).toBe(true)
  })

  it('未命中返回 false', () => {
    expect(entryMatches(entry(), 'nope')).toBe(false)
  })

  it('空词永不命中（含空消息续行）', () => {
    expect(entryMatches(entry({ message: '', isContinuation: true }), '')).toBe(false)
  })

  it('续行按 message 匹配', () => {
    expect(entryMatches(entry({ message: 'at com.foo.Bar', isContinuation: true }), 'com.foo')).toBe(true)
  })
})

describe('findMatchedIndices', () => {
  it('返回命中行下标，跳过未命中行', () => {
    const entries = [
      entry({ id: 1, message: 'alpha' }),
      entry({ id: 2, message: 'beta' }),
      entry({ id: 3, message: 'ALPHA two' }),
    ]
    expect(findMatchedIndices(entries, 'alpha')).toEqual([0, 2])
    expect(findMatchedIndices(entries, 'beta')).toEqual([1])
  })

  it('空词返回空', () => {
    expect(findMatchedIndices([entry()], '')).toEqual([])
  })
})
