"""How far the verifier got with the classes of an OAT file, and an end of the build where it got nowhere with many (tools/android9-art-image.sh).

    python states.py [--most N] [--show] <x.odex> <x.dex> [<y.odex> <y.dex> ...]

An OAT file says of each class of its DEX file whether it was found sound as it was compiled. One that was not -- because
what it names was not there for the compiler, as until 2026-12-26 half of Megler's framework was not for the other half --
is verified by the phone, at each start of each app that comes to it. Nothing else tells of it: all works, and slowly.
With --most, more of them than that in all is the build's end (exit 1).
"""
import collections
import struct
import sys

VERIFIED = 11       # ART 9's ClassStatus: 9 to be verified again as it runs, 11 verified, 12 its superclass validated, 14 initialised; 0 not looked at.


def classes(dex):
    """The classes a DEX file defines, in its order."""
    strings, types = struct.unpack_from("<I", dex, 60)[0], struct.unpack_from("<I", dex, 68)[0]
    count, at = struct.unpack_from("<II", dex, 96)
    for i in range(count):
        name = struct.unpack_from("<I", dex, strings + 4 * struct.unpack_from("<I", dex, types + 4 * struct.unpack_from("<I", dex, at + 32 * i)[0])[0])[0]
        while dex[name] & 0x80:
            name += 1
        name += 1
        yield dex[name:dex.index(b"\0", name)].decode("utf-8", "replace")


def states(odex, count):
    """Each class's state in an OAT file of one DEX file."""
    sections = struct.unpack_from("<I", odex, 32)[0]
    size, number, names = struct.unpack_from("<HHH", odex, 46)
    table = [struct.unpack_from("<10I", odex, sections + size * i) for i in range(number)]
    base = next(s[4] for s in table if odex[table[names][4] + s[0]:].startswith(b".rodata\0"))

    def word(at):
        return struct.unpack_from("<I", odex, base + at)[0]

    if odex[base:base + 4] != b"oat\n" or word(20) != 1:
        sys.exit("states: not an OAT file of one DEX file")
    at = word(24)
    at += 4 + word(at)                       # its location; then the DEX file's checksum, its place, the classes' places
    of = word(at + 8)
    for i in range(count):
        place = word(of + 4 * i)
        yield struct.unpack_from("<h", odex, base + place)[0] if place else 0


def main(args):
    most, show, files = None, False, []
    while args:
        a = args.pop(0)
        if a == "--most":
            most = int(args.pop(0))
        elif a == "--show":
            show = True
        else:
            files.append(a)
    left = []
    counted = collections.Counter()
    for odex, dex in zip(files[::2], files[1::2]):
        with open(dex, "rb") as f:
            names = list(classes(f.read()))
        with open(odex, "rb") as f:
            for name, state in zip(names, states(f.read(), len(names))):
                counted[state >= VERIFIED] += 1
                # (Android 9's own of that name is on the boot class path, and stands before it.)
                if state < VERIFIED and not name.startswith("Lorg/json/"):
                    left.append(name)
    print("states: %d classes verified as they were compiled, %d left to the phone%s" % (
        counted[True], len(left), (": " + ", ".join(left if show else left[:12]) + (" ..." if len(left) > 12 and not show else "")) if left else ""))
    if most is not None and len(left) > most:
        sys.exit("states: more than %d: what do they name that the compiler was not given?" % most)


if __name__ == "__main__":
    main(sys.argv[1:])
