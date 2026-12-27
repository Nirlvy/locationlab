"""离线汇总自有测试端的换点观察。CSV 用设备代号和 SDK 名称及版本，不填坐标或设备标识。

device,sdk,mode,api,scenario,point,first_ms,stale,after_stop,outside
A,Android35,mock,GPS,foreground,1,350,0,0,
A,Android35,root,GPS,foreground,1,timeout,1,0,0

point 是每组内唯一的换点序号，两种模式按相同顺序运行。first_ms 填首条新鲜命中的
毫秒数，观察至少 15 秒仍未命中可填 timeout。后三列为旧点、停止后新产生的模拟读数、
未参与端误收，1 表示出现，0 表示已核对且未出现。未测的指标留空。
"""
import argparse
import csv
from collections import defaultdict
from math import inf


KEYS = ('device', 'sdk', 'api', 'scenario')
REQUIRED = {*KEYS, 'mode', 'point'}
FLAGS = ('stale', 'after_stop', 'outside')


def observations(stream):
    reader = csv.DictReader(stream, strict=True)
    header = reader.fieldnames or []
    if (len(set(header)) != len(header)
            or not REQUIRED <= set(header) <= REQUIRED | {'first_ms', *FLAGS}):
        raise ValueError('表头不符合模板，请运行 --help 查看示例')
    groups = defaultdict(lambda: {'mock': {}, 'root': {}})
    for row in reader:
        if None in row:
            raise ValueError(f'第 {reader.line_num} 行列数超出表头')
        key = tuple((row[k] or '').strip() for k in KEYS)
        mode = (row['mode'] or '').strip()
        point = (row['point'] or '').strip()
        if (not all(v and v.isprintable() for v in key) or mode not in ('mock', 'root')
                or not point.isdecimal() or len(point) > 12):
            raise ValueError(f'第 {reader.line_num} 行分组、模式或序号无效')
        trials = groups[key][mode]
        if int(point) in trials:
            raise ValueError(f'第 {reader.line_num} 行换点序号重复')
        first = (row.get('first_ms') or '').strip()
        flags = [(row.get(k) or '').strip() for k in FLAGS]
        if ((first not in ('', 'timeout') and (not first.isdecimal() or len(first) > 12))
                or any(f not in ('', '0', '1') for f in flags)):
            raise ValueError(f'第 {reader.line_num} 行延迟或标记无效')
        latency = inf if first == 'timeout' else int(first) if first else None
        trials[int(point)] = (latency, *[int(f) if f else None for f in flags])
    return groups


def rate(values, matches=bool):
    known = [v for v in values if v is not None]
    return f'{sum(map(matches, known))}/{len(known)}' if known else '未测'


def compare(stream):
    groups = observations(stream)
    print('设备\tSDK\t接口\t场景\t模式\t记录数\t同序号数\t5秒内\t15秒内\t超时\t旧点\t停止后新增\t范围外误收')
    if not groups:
        print('未测')
    for key, modes in sorted(groups.items()):
        paired = len(modes['mock'].keys() & modes['root'].keys())
        for mode, trials in modes.items():
            elapsed = [row[0] for row in trials.values()]
            print(*key, mode, len(trials), paired,
                  rate(elapsed, lambda t: t <= 5000),
                  rate(elapsed, lambda t: t <= 15000),
                  rate(elapsed, lambda t: t == inf),
                  *(rate(row[i] for row in trials.values()) for i in range(1, 4)), sep='\t')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('csv', help='本地 UTF-8 CSV 文件')
    args = parser.parse_args()
    try:
        with open(args.csv, encoding='utf-8-sig', newline='') as source:
            compare(source)
    except (OSError, UnicodeError, csv.Error) as error:
        parser.error(f'无法读取 UTF-8 CSV 文件（{type(error).__name__}）')
    except ValueError as error:
        parser.error(str(error))
