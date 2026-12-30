"""Prepare local RadarBase archives for the private Touareg+ installation."""
import argparse
from hashlib import sha256
from pathlib import Path
import re
import struct
import zlib

HEADER = struct.Struct('>4s5I')
RECORD = struct.Struct('>iiii2sHHHBBBBB3x')
OLD_RECORD = struct.Struct('>iiiiHHHHBBBBB3x')
MAIN_NAME = re.compile(r'hs-(\d{12})-(\d{8})-r2\.tpr')
HISTORY = 'alt-map-history.tpr'
DEVICES = frozenset('SC RL BL DM VD PT DP WC PC SS MK BX LC MC PK AM AP AS AE SH TN MB OC CP'.split())


def checked(data, signature):
    magic, date, build, count, step, checksum = HEADER.unpack_from(data)
    if (magic != signature or step != RECORD.size or not 1 <= count or
            len(data) != HEADER.size + count * step or len(data) > 16 * 1024 * 1024 or
            zlib.crc32(data[24:], zlib.crc32(data[:20])) != checksum):
        raise ValueError('Invalid map header or checksum')
    return date, build, count


def index(data):
    checked(data, b'TPR1')
    previous = -90000001
    cameras = 0
    pages = bytearray()
    for offset in range(24, len(data), 4096):
        page = data[offset:offset + 4096]
        section = False
        for ident, y, x, link, tag, heading, front, rear, speed, avg, angle, mode, role in RECORD.iter_unpack(page):
            if (ident <= 0 or y < previous or not -90000000 <= y <= 90000000 or
                    abs(x) > 180000000 or heading >= 360 or not 0 < front <= 2000 or
                    rear > 2000 or angle > 180 or mode > 4 or role > 3):
                raise ValueError('Invalid camera record')
            previous = y
            cameras += tag.decode('ascii') in DEVICES
            section |= role >= 2
        pages.extend(struct.pack('>iIB', previous, zlib.crc32(page), section))
    result = data[:24] + struct.pack('>I', cameras) + pages
    return result + struct.pack('>I', zlib.crc32(result))


def history_tpr(data):
    date, _, count = checked(data, b'DZR1')
    records = bytearray()
    for ident, y, x, link, kind, heading, front, rear, speed, avg, angle, mode, role in OLD_RECORD.iter_unpack(data[24:]):
        if link or kind or front or rear or speed or avg or angle or mode or role:
            raise ValueError('Expected the archived statistical coordinates')
        # AP carries the historical mobile-site category. The history reader
        # uses the coordinates and course for a zone-level warning.
        records.extend(RECORD.pack(ident, y, x, 0, b'AP', heading, 1, 0, 0, 0, 0, 0, 0))
    header = struct.pack('>4s4I', b'TPR1', date, date, count, RECORD.size)
    return header + struct.pack('>I', zlib.crc32(records, zlib.crc32(header))) + records


def read_bundle(folder):
    names = sorted(p.name for p in folder.iterdir() if MAIN_NAME.fullmatch(p.name))
    if len(names) != 1:
        raise ValueError('Expected one alternate main map')
    name = names[0]
    date, build, count = checked((folder / name).read_bytes(), b'TPR1')
    if str(date) != name[3:11] or str(build) != name[16:24]:
        raise ValueError('Alternate map filename does not match map metadata')
    sources = [(name, folder / name)]
    history = folder / HISTORY
    if not history.is_file():
        candidates = sorted(path for path in folder.glob('*-history.tpr') if path.is_file())
        if len(candidates) > 1:
            raise ValueError('Expected one alternate history map')
        if candidates:
            history = candidates[0]
    if history.is_file():
        sources.append((HISTORY, history))
    assets = {}
    notes = []
    for name, path in sources:
        data = path.read_bytes()
        indexed = path.with_name(path.name + '.idx').read_bytes()
        if indexed != index(data):
            raise ValueError('Incorrect index for ' + name)
        date, _, count = checked(data, b'TPR1')
        notes.append(f'{name} {date} {count} {sha256(data).hexdigest()}')
        assets[name] = data
        assets[name + '.idx'] = indexed
    return assets, ('RadarBase archive\n' + '\n'.join(notes) + '\n').encode()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('main', type=Path, help='Previously converted main hs-*.tpr')
    parser.add_argument('out', type=Path)
    parser.add_argument('--history', type=Path, help='Decoded statistical DZR1 snapshot')
    args = parser.parse_args()
    if not MAIN_NAME.fullmatch(args.main.name):
        parser.error('expected hs-YYYYMMDDHHMM-YYYYMMDD-r2.tpr')
    args.out.mkdir(parents=True, exist_ok=True)
    maps = {args.main.name: args.main.read_bytes()}
    if args.history:
        maps[HISTORY] = history_tpr(args.history.read_bytes())
    for name, data in maps.items():
        indexed = index(data)
        (args.out / name).write_bytes(data)
        (args.out / (name + '.idx')).write_bytes(indexed)
    print(read_bundle(args.out)[1].decode(), end='')
