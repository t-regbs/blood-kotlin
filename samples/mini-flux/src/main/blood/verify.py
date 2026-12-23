"""Build the host cdylib and compare every simulation tick to Mini Flux v1.

Run with Python 3.9+ after an Android build, or set BLOOD_EXECUTABLE.
This offline check requires neither an Android SDK nor third-party Python packages.
"""

import ctypes
from itertools import product
import json
import math
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile


HERE = Path(__file__).resolve().parent
GRADLE_HOME = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
COMPILER = os.environ.get("BLOOD_EXECUTABLE") or next((str(path) for path in (
    HERE.parents[4] / ".tools/blood/bin/blood",
    GRADLE_HOME / "blood/0.0.19/bin/blood",
) if path.is_file()), "blood")
REFERENCE = json.loads((HERE.parents[4] / "docs/fixtures/mini-flux-v1.json").read_text())
MIB = 1 << 20
FRAME_SIZE = 32 * MIB
PARTICLE_OFFSET = 10 * MIB
PARTICLE = struct.Struct("<3f68x")
NEIGHBORS = tuple(product((-1, 0, 1), repeat=3))


class Components:
    def __init__(self, count):
        self.parent = list(range(count))

    def root(self, index):
        parents = self.parent
        while parents[index] != index:
            parents[index] = parents[parents[index]]
            index = parents[index]
        return index

    def join(self, a, b):
        self.parent[self.root(a)] = self.root(b)

    def sizes(self):
        sizes = {}
        for index in range(len(self.parent)):
            root = self.root(index)
            sizes[root] = sizes.get(root, 0) + 1
        return sorted(sizes.values(), reverse=True)


def body_groups(positions):
    radius = REFERENCE["neighborRadius"]
    cells = {}
    groups = Components(len(positions))
    for i, (x, y, z) in enumerate(positions):
        cell = (math.floor(x / radius), math.floor(y / radius), math.floor(z / radius))
        for dx, dy, dz in NEIGHBORS:
            here = (cell[0] + dx, cell[1] + dy, cell[2] + dz)
            for j in cells.get(here, ()):
                a, b, c = positions[j]
                if (a-x)**2 + (b-y)**2 + (c-z)**2 < radius**2:
                    groups.join(i, j)
        cells.setdefault(cell, []).append(i)
    return groups.sizes()


def verify_frame(frame, tick, checkpoint):
    vertices, indices, beads, elapsed, body, total = struct.unpack_from("<6I", frame, 48)
    assert elapsed == tick and body == REFERENCE["bodyParticles"] and total == REFERENCE["particles"]
    assert 0 < vertices <= 160000 and 0 < indices <= 960000 and indices % 3 == 0
    assert REFERENCE["mistBeads"] <= beads <= 2048
    assert all(map(math.isfinite, struct.unpack_from(f"<{6 * vertices}f", frame, 256)))
    assert all(map(math.isfinite, struct.unpack_from(f"<{4 * beads}f", frame, 8 * MIB)))

    body_end = PARTICLE_OFFSET + PARTICLE.size * body
    positions = list(PARTICLE.iter_unpack(frame[PARTICLE_OFFSET:body_end]))
    groups = body_groups(positions)
    if checkpoint:
        centroid = [round(sum(axis) / body, 3) for axis in zip(*positions)]
        bounds = [round(n, 3) for axis in zip(*positions) for n in (min(axis), max(axis))]
        assert groups == checkpoint["groups"], (tick, groups)
        assert centroid == checkpoint["centroid"], (tick, centroid)
        assert bounds == checkpoint["bounds"], (tick, bounds)
        assert [vertices, indices] == checkpoint["surface"], (tick, vertices, indices)

    mesh = Components(vertices)
    for a, b, c in struct.iter_unpack("<3I", frame[4*MIB:4*MIB+indices*4]):
        assert a < vertices and b < vertices and c < vertices
        mesh.join(a, b)
        mesh.join(a, c)
    return groups, sum(size >= 150 for size in mesh.sizes())


def replay(run, frame, name, mode):
    expected = {p["tick"]: p for p in REFERENCE["checkpoints"][name]}
    changes = {"body": [], "mesh": []}
    last = None
    for tick in range(151):
        struct.pack_into("<5I", frame, 0, 0x464C5558, 1, mode, int(tick == 0), 0)
        run(0 if tick == 0 else 1)
        groups, meshes = verify_frame(frame, tick, expected.get(tick))
        if last is None or last[0] != groups:
            changes["body"].append([tick, *groups])
        if last is None or last[1] != meshes:
            changes["mesh"].append([tick, meshes])
        last = groups, meshes
    assert changes == REFERENCE["transitions"][name], (name, changes)
    print(name, len(expected), "checkpoints and all transitions matched")


def live_input(run, frame):
    struct.pack_into("<5I", frame, 0, 0x464C5558, 1, 0, 1, 0)
    run(0)
    struct.pack_into("<I", frame, 12, 0)
    for event in (1, 2, 0, 3, 4, 1, 5, 6):
        struct.pack_into("<I6f", frame, 16, event, -29.0, -7.0, 1.0, 0.25, 0.1, -0.8)
        run(3)
    assert struct.unpack_from("<I", frame, 60)[0] == 24
    run(-1, error=2)
    run(4, error=2)
    run(0, error=1, size=FRAME_SIZE - 1)
    struct.pack_into("<f", frame, 36, math.nan)
    run(0, error=2)
    struct.pack_into("<f", frame, 36, 0.0)
    struct.pack_into("<I", frame, 16, 0)
    struct.pack_into("<f", frame, PARTICLE_OFFSET, math.inf)
    run(1, error=2)


def pair_overflow_and_reset(run, frame):
    ctypes.memset(ctypes.addressof(frame) + PARTICLE_OFFSET, 0, REFERENCE["particles"] * PARTICLE.size)
    run(1, error=4)
    assert struct.unpack_from("<3I", frame, 48) == (0, 0, 0)
    struct.pack_into("<I", frame, 12, 1)
    run(0)
    verify_frame(frame, 0, REFERENCE["checkpoints"]["pull"][0])


def verify(dylib):
    lib = ctypes.CDLL(str(dylib))
    lib.advance_frame.argtypes = [ctypes.c_int32, ctypes.c_void_p, ctypes.c_size_t]
    lib.advance_frame.restype = ctypes.c_int32
    lib.blood_last_trap_msg.restype = ctypes.c_char_p
    frame = ctypes.create_string_buffer(FRAME_SIZE)

    def run(ticks, error=0, size=FRAME_SIZE):
        status = lib.advance_frame(ticks, frame, size)
        code = lib.blood_last_trap_code()
        assert code == 0, (code, lib.blood_last_trap_msg())
        assert status == error, (status, error)

    for mode, name in enumerate(("pull", "flick", "splash"), 1):
        replay(run, frame, name, mode)
    live_input(run, frame)
    pair_overflow_and_reset(run, frame)
    print("Live input, invalid calls, neighbor overflow and reset passed")


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Re-run without Python optimizations to enable assertions")
    with tempfile.TemporaryDirectory() as output:
        libname = "libflux.dylib" if sys.platform == "darwin" else "libflux.so"
        path = Path(output) / libname
        subprocess.run([
            COMPILER, "--db", str(path.parent / "db"),
            "build", "flux", "--emit", "cdylib", "-o", str(path),
        ], cwd=HERE, check=True)
        verify(path)
