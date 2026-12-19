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
        if len(data) < 52 or data[:4] != b'\x7fELF' or data[4] not in (1, 2) or data[5] != 1:
            raise ValueError(f'Unexpected native format: {name}')
        # ELF32 and ELF64 store e_phoff, e_phentsize and p_align at different offsets.
        wide = data[4] == 2
        abi = name.split('/')[1]
        if abi in ('arm64-v8a', 'x86_64', 'armeabi-v7a', 'x86') and wide != ('64' in abi):
            raise ValueError(f'ABI and ELF class disagree: {name}')
        if wide and len(data) < 64:
            raise ValueError(f'Truncated ELF64 header: {name}')
        word = '<Q' if wide else '<I'
        offset = struct.unpack_from(word, data, 32 if wide else 28)[0]
        size, count = struct.unpack_from('<HH', data, 54 if wide else 42)
        if size < (56 if wide else 32) or offset + size * count > len(data):
            raise ValueError(f'Invalid program headers: {name}')
        # Android checks 16 KB pages on 64-bit ABIs, while ARMv7 uses 4 KB pages.
        required = 16384 if wide else 4096
        aligns, loads, relro_ends = [], [], []
        for i in range(count):
            row = offset + size * i
            kind = struct.unpack_from('<I', data, row)[0]
            address = struct.unpack_from(word, data, row + (16 if wide else 8))[0]
            length = struct.unpack_from(word, data, row + (40 if wide else 20))[0]
            if kind == 1:  # PT_LOAD
                file_offset = struct.unpack_from(word, data, row + (8 if wide else 4))[0]
                if (address - file_offset) % required:
                    raise ValueError(f'Misaligned file offset: {name}')
                aligns.append(struct.unpack_from(word, data, row + (48 if wide else 28))[0])
                flags = struct.unpack_from('<I', data, row + (4 if wide else 24))[0]
                if flags & 2:
                    loads.append((address, address + length))
            elif kind == 0x6474e552:  # PT_GNU_RELRO
                relro_ends.append(address + length)
        relro_ok = all(end % required == 0 or not any(start <= end < stop for start, stop in loads)
                       for end in relro_ends)
        valid = bool(aligns) and all(a >= required and (a & (a - 1)) == 0 for a in aligns)
        report['native_libraries'].append({'name': name, 'elf_bits': 64 if wide else 32,
                                           'load_alignments': aligns,
                                           'required_alignment': required, 'relro_ok': relro_ok,
                                           'alignment_ok': valid and relro_ok,
                                           'supports_16kb_alignment': bool(aligns) and min(aligns) >= 16384})
report['payload_ok'] = report['has_manifest'] and report['has_dex']
report['all_native_16kb_aligned'] = all(row['supports_16kb_alignment'] for row in report['native_libraries'])
report['abi_alignment_ok'] = all(row['alignment_ok'] for row in report['native_libraries'])
text = json.dumps(report, ensure_ascii=False, indent=2)
if args.output:
    args.output.write_text(text, encoding='utf8')
print(text)
if not report['payload_ok'] or not report['abi_alignment_ok']:
    raise SystemExit(1)
