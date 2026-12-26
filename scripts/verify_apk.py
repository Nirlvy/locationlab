"""Verify the ARM64 LocationLab APK and its native-library page alignment."""
import argparse
import hashlib
import json
import struct
import zipfile
from pathlib import Path

MAP_LIBRARY = 'lib/arm64-v8a/libmaplibre.so'
EM_AARCH64 = 183
PAGE_SIZE = 16384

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
    if names.count(MAP_LIBRARY) != 1:
        parser.error(f'Expected exactly one {MAP_LIBRARY}')
    for name in names:
        if not name.endswith('.so'):
            continue
        if not name.startswith('lib/arm64-v8a/') or name.count('/') != 2:
            parser.error(f'Unexpected native library (arm64-v8a only): {name}')
        data = archive.read(name)
        # Check the ELF class, byte order and machine independently of the directory name.
        if (len(data) < 64 or data[:6] != b'\x7fELF\x02\x01'
                or struct.unpack_from('<H', data, 18)[0] != EM_AARCH64):
            parser.error(f'Expected a little-endian ARM64 ELF library: {name}')
        offset = struct.unpack_from('<Q', data, 32)[0]
        size, count = struct.unpack_from('<HH', data, 54)
        if size < 56 or offset + size * count > len(data):
            raise ValueError(f'Invalid program headers: {name}')
        aligns, loads, relro_ends = [], [], []
        for i in range(count):
            row = offset + size * i
            kind, flags, file_offset, address, _, _, length, alignment = struct.unpack_from(
                '<IIQQQQQQ', data, row)
            if kind == 1:  # PT_LOAD
                if (address - file_offset) % PAGE_SIZE:
                    raise ValueError(f'Misaligned file offset: {name}')
                aligns.append(alignment)
                if flags & 2:
                    loads.append((address, address + length))
            elif kind == 0x6474e552:  # PT_GNU_RELRO
                relro_ends.append(address + length)
        relro_ok = all(end % PAGE_SIZE == 0 or not any(start <= end < stop for start, stop in loads)
                       for end in relro_ends)
        valid = bool(aligns) and all(a >= PAGE_SIZE and (a & (a - 1)) == 0 for a in aligns)
        report['native_libraries'].append({'name': name, 'elf_bits': 64,
                                           'load_alignments': aligns,
                                           'required_alignment': PAGE_SIZE, 'relro_ok': relro_ok,
                                           'alignment_ok': valid and relro_ok,
                                           'supports_16kb_alignment': valid})
report['payload_ok'] = report['has_manifest'] and report['has_dex']
report['all_native_16kb_aligned'] = all(row['supports_16kb_alignment'] for row in report['native_libraries'])
report['abi_alignment_ok'] = all(row['alignment_ok'] for row in report['native_libraries'])
text = json.dumps(report, ensure_ascii=False, indent=2)
if args.output:
    args.output.write_text(text, encoding='utf8')
print(text)
if not report['payload_ok'] or not report['abi_alignment_ok']:
    raise SystemExit(1)
