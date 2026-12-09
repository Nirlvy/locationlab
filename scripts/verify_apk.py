"""Inspect package payload and native-library page alignment without executing it."""
import argparse
import hashlib
import json
import struct
import zipfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('apk', type=Path)
parser.add_argument('--output', type=Path)
args = parser.parse_args()
report = {'apk': args.apk.name, 'size_bytes': args.apk.stat().st_size,
          'sha256': hashlib.sha256(args.apk.read_bytes()).hexdigest(), 'native_libraries': []}
with zipfile.ZipFile(args.apk) as archive:
    names = archive.namelist()
    report['has_manifest'] = 'AndroidManifest.xml' in names
    report['has_dex'] = 'classes.dex' in names
    report['xposed_entry'] = archive.read('assets/xposed_init').decode().strip() if 'assets/xposed_init' in names else None
    for name in names:
        if not name.endswith('.so'):
            continue
        data = archive.read(name)
        if data[:4] != b'\x7fELF' or data[4] != 2 or data[5] != 1:
            raise ValueError(f'Unexpected native format: {name}')
        offset = struct.unpack_from('<Q', data, 32)[0]
        size, count = struct.unpack_from('<HH', data, 54)
        aligns = []
        for i in range(count):
            row = offset + size * i
            if struct.unpack_from('<I', data, row)[0] == 1:
                aligns.append(struct.unpack_from('<Q', data, row + 48)[0])
        report['native_libraries'].append({'name': name, 'load_alignments': aligns,
                                           'supports_16kb_alignment': bool(aligns) and min(aligns) >= 16384})
report['payload_ok'] = report['has_manifest'] and report['has_dex']
report['all_native_16kb_aligned'] = all(row['supports_16kb_alignment'] for row in report['native_libraries'])
text = json.dumps(report, ensure_ascii=False, indent=2)
if args.output:
    args.output.write_text(text, encoding='utf8')
print(text)
if not report['payload_ok'] or not report['all_native_16kb_aligned']:
    raise SystemExit(1)
