"""Renders the 1024x1024 iOS app icon (shield + Bluetooth rune), same design as
the Android adaptive icon. Pure Python (zlib + struct), no image libraries."""
import struct
import sys
import zlib

N = 1024
S = N / 108  # Android vector viewport is 108x108
BG, SHIELD, RUNE = (0x0B, 0x1B, 0x33), (0x38, 0xBD, 0xF8), (0xFF, 0xFF, 0xFF)


def bezier(p0, p1, p2, p3, steps=24):
    return [tuple((1 - t) ** 3 * a + 3 * (1 - t) ** 2 * t * b + 3 * (1 - t) * t * t * c + t ** 3 * d
                  for a, b, c, d in zip(p0, p1, p2, p3)) for t in (i / steps for i in range(steps + 1))]


# Shield path: M54,22 L80,32 L80,54 C80,71 69,82 54,88 C39,82 28,71 28,54 L28,32 Z
shield = [(54, 22), (80, 32), (80, 54)] + bezier((80, 54), (80, 71), (69, 82), (54, 88))[1:] \
    + bezier((54, 88), (39, 82), (28, 71), (28, 54))[1:] + [(28, 32)]
shield = [(x * S, y * S) for x, y in shield]
rune = [(44, 45), (64, 63), (54, 72), (54, 36), (64, 45), (44, 63)]
rune = [(x * S, y * S) for x, y in rune]
half_width = 2.5 * S


def inside(px, py, poly):
    hit = False
    j = len(poly) - 1
    for i in range(len(poly)):
        xi, yi = poly[i]
        xj, yj = poly[j]
        if (yi > py) != (yj > py) and px < (xj - xi) * (py - yi) / (yj - yi) + xi:
            hit = not hit
        j = i
    return hit


def near_rune(px, py):
    for (ax, ay), (bx, by) in zip(rune, rune[1:]):
        dx, dy = bx - ax, by - ay
        t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)))
        if (px - ax - t * dx) ** 2 + (py - ay - t * dy) ** 2 <= half_width ** 2:
            return True
    return False


rows = bytearray()
for y in range(N):
    rows.append(0)
    for x in range(N):
        px, py = x + 0.5, y + 0.5
        color = RUNE if near_rune(px, py) else SHIELD if inside(px, py, shield) else BG
        rows.extend(color)


def chunk(tag, data):
    return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)


png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", N, N, 8, 2, 0, 0, 0)) \
    + chunk(b"IDAT", zlib.compress(bytes(rows), 9)) + chunk(b"IEND", b"")
open(sys.argv[1], "wb").write(png)
print(f"{len(png)} bytes")
