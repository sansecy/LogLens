import { describe, expect, it } from 'vitest'
import { DICT, format, msg, resolveAuto, t, tMsg } from '../core/Strings'

describe('Strings 字典', () => {
  it('中英文字典 key 集合一致且非空', () => {
    const zh = Object.keys(DICT.zh)
    const en = Object.keys(DICT.en)
    expect(zh.length).toBeGreaterThan(0)
    expect([...zh].sort()).toEqual([...en].sort())
  })

  it('模板占位符连续且不重复', () => {
    const pattern = /{(\d+)}/g
    for (const [key, template] of Object.entries(DICT.zh)) {
      const indices = [...template.matchAll(pattern)].map(m => Number(m[1]))
      expect(indices, `key=${key} 占位符重复`).toEqual([...new Set(indices)])
      if (indices.length > 0) {
        expect(indices.slice().sort(), `key=${key} 占位符不连续`).toEqual(
          Array.from({ length: Math.max(...indices) + 1 }, (_, i) => i),
        )
      }
    }
  })
})

describe('t / tMsg', () => {
  it('按语言翻译', () => {
    expect(t('zh', 'device.label')).toBe('设备')
    expect(t('en', 'device.label')).toBe('Device')
    expect(t('en', 'find.noResults')).toBe('No results')
  })

  it('占位符替换（数字与字符串参数）', () => {
    expect(t('zh', 'count.display', 3, 10)).toBe('显示 3 / 共 10 条')
    expect(t('en', 'count.display', 3, 10)).toBe('Showing 3 / 10 entries')
    expect(t('zh', 'msg.processRestarted', 'my.app', 4242)).toBe('进程 my.app 已重启，重新锁定 PID=4242')
  })

  it('tMsg 翻译 Msg 结构', () => {
    expect(tMsg('zh', msg('msg.adbUnavailable', 'boom'))).toBe('adb 不可用：boom')
    expect(tMsg('en', msg('msg.adbUnavailable', 'boom'))).toBe('adb unavailable: boom')
    expect(tMsg('en', { key: 'msg.exportDone', args: ['5', '/tmp/a.txt'] })).toBe('Exported 5 log entries to /tmp/a.txt')
  })

  it('缺 key 回退返回 key 本身', () => {
    expect(t('zh', 'no.such.key')).toBe('no.such.key')
    expect(tMsg('en', msg('no.such.key', 'x'))).toBe('no.such.key')
  })
})

describe('resolveAuto', () => {
  it('zh 开头视为中文，其余英文', () => {
    expect(resolveAuto('zh-cn')).toBe('zh')
    expect(resolveAuto('zh-TW')).toBe('zh')
    expect(resolveAuto('en')).toBe('en')
    expect(resolveAuto('ja')).toBe('en')
  })
})

describe('format', () => {
  it('重复占位符全部替换', () => {
    expect(format('{0} {1} {0}', ['a', 'b'])).toBe('a b a')
  })
})
