"""gdb script for a WebKitGTK web process core: what string was the garbage collector walking?

The crash this reads is JSC::MarkedBlock::aboutToMarkSlow called from JSString::visitChildren: a
rope (a string made by joining others) whose piece sits in a block that is already gone. Prints the
rope, the pieces that can still be read, and the memory that points at it. Layout: JSString.h, 64-bit.
    gdb -batch -x jsc-rope.py <WebKitWebProcess> <core>
"""
import struct

import gdb

INF = gdb.selected_inferior()
LOW48 = (1 << 48) - 1


def mem(a, n):
    try:
        return bytes(INF.read_memory(a, n))
    except (gdb.error, OverflowError, ValueError):
        return None


def impl(p):
    h = mem(p, 24)
    if not h:
        return None
    _, n, data, flags = struct.unpack('<IIQI', h[:20])
    wide = 1 if flags & 4 else 2
    if not 0 < n < 5_000_000:
        return None
    d = mem(data, min(n, 160) * wide)
    return d and f'[{n}] {d.decode("latin-1" if wide == 1 else "utf-16-le", "replace")!r}'


def fibers(b):
    q1, = struct.unpack('<Q', b[8:16])
    length, f1l, f1h, f2l, f2h = struct.unpack('<IIHHI', b[16:32])
    return q1 & 7, length, (q1 & LOW48 & ~7, f1l | f1h << 32, f2l | f2h << 16)


def is_string(p):
    b = mem(p, 16)
    return bool(b) and p % 16 == 0 and b[5] == 2


def show(p, depth=0):
    pad = '  ' * depth
    b = mem(p, 32) or mem(p, 16)
    if not b:
        print(f'{pad}{p:#x} unreadable')
        return
    q1, = struct.unpack('<Q', b[8:16])
    if b[5] != 2:
        print(f'{pad}{p:#x} NOT A STRING {b.hex(" ", 8)}')
    elif q1 & 1:
        flags, length, fs = fibers(b)
        print(f'{pad}{p:#x} rope length={length} flags={flags} state={b[7]}')
        if depth < 6:
            for f in fs[:2] if flags & 2 else fs:
                if f and not (flags & 2 and f == fs[0]):
                    show(f, depth + 1)
    else:
        print(f'{pad}{p:#x} text state={b[7]} {impl(q1)}')


def ranges():
    for line in gdb.execute('info files', to_string=True).splitlines():
        w = line.split()
        if len(w) > 4 and w[1] == '-' and w[3] == 'is' and w[4].startswith('load'):
            yield int(w[0], 16), int(w[2], 16)


def holders(p):
    n = 0
    for lo, hi in ranges():
        at = lo
        while n < 12:
            try:
                at = INF.search_memory(at, hi - at, struct.pack('<Q', p)[:6])
            except gdb.error:
                break
            if at is None:
                break
            n += 1
            start = (at & ~7) - 32
            q = mem(start, 80)
            print(f'  held at {at:#x}: {q.hex(" ", 8) if q else None}')
            for v in struct.unpack('<10Q', q) if q else ():
                if is_string(v) and v != p:
                    show(v, 2)
            at += 1


def main():
    f = gdb.newest_frame()
    while f and 'aboutToMarkSlow' not in (f.name() or ''):
        f = f.older()
    if not f:
        print('no aboutToMarkSlow frame')
        return
    f = f.older()
    seen = set()
    for r in ('rbx', 'rbp', 'r12', 'r13', 'r14', 'r15'):
        v = int(f.read_register(r)) & (1 << 64) - 1
        if v not in seen and is_string(v):
            seen.add(v)
            print(f'{r}:')
            show(v)
            b = mem(v, 16)
            if b[8] & 1:
                holders(v)
    print('rope done, strings in registers:', len(seen))


if not gdb.parameter('args') == 'define-only':
    main()
