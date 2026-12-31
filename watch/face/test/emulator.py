#!/usr/bin/env python3
"""Shows CLI Face on Pebble's emulator. Each check looks at the part of the screen that should change.

The emulator takes no notice of being told that Bluetooth is off, so "no phone" is only tried on the real watch.

  ~/.local/share/uv/tools/pebble-tool/bin/python test/emulator.py [folder for the pictures]
"""
import importlib.util, struct, sys, threading, time, uuid
from pathlib import Path

from libpebble2.communication.transports.qemu import MessageTargetQemu
from libpebble2.communication.transports.qemu.protocol import QemuBattery, QemuTimeFormat, QemuTimelinePeek
from libpebble2.protocol.system import SetUTC, TimeMessage

HERE = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location('cli_watch', HERE.parent / 'test/emulator.py')
cli_watch = importlib.util.module_from_spec(spec); spec.loader.exec_module(cli_watch)
NOW, UTC = cli_watch.NOW, cli_watch.UTC  # Wednesday 4 March 2026, 10:08
cli_watch.APP, cli_watch.PANELS = uuid.UUID('d1040989-6848-47e9-9a63-9d784db158b7'), 1
STEPS, ACTIVE, RESTING_KCAL, KCAL, DISTANCE, SLEEP, DEEP, HEALTH, HEART = 0, 1, 2, 3, 4, 5, 6, 12, 13  # Not in libpebble2, but in pebble-tool's emucontrol.py
# Where things are: left, top, right, bottom.
CLOCK, HALF, DATE, CORNER = (6, 18, 194, 72), (6, 74, 50, 95), (58, 74, 194, 95), (116, 0, 192, 17)
ONE, TWO, THREE, FOUR, FIVE, SIX = ((x, y + 10, x + 88, y + 32) for y in (106, 148, 190) for x in (6, 106))
YELLOW = (255, 255, 85)


class Face(cli_watch.Watch):
    def tell(self, packet, seconds=.7): self.pebble.transport.send_packet(packet, target=MessageTargetQemu()); time.sleep(seconds)
    def health(self, protocol, data): self.pebble.transport.send_packet(data, target=MessageTargetQemu(protocol=protocol, raw=True))
    def counted(self, steps):
        for metric, value in ((STEPS, steps), (ACTIVE, 2520), (RESTING_KCAL, 1500), (KCAL, 420), (DISTANCE, 4260), (SLEEP, 25500), (DEEP, 6000)):
            self.health(HEALTH, struct.pack('>Bi', metric, value))
    def beat(self, pulse): self.health(HEART, struct.pack('>Bb', pulse, 4))
    def clock(self, at): self.pebble.send_packet(TimeMessage(message=SetUTC(unix_time=at, utc_offset=UTC, tz_name='Brisbane'))); time.sleep(1)
    def until(self, name, before, *boxes, seconds=12):
        """The watch takes its time to notice some things. Waits until exactly these parts are different from before."""
        end = time.time() + seconds
        while True:
            after = self.shot(name)
            try: changed(before, after, *boxes); return after
            except AssertionError:
                if time.time() > end: raise
            time.sleep(.5)


def part(picture, box): return picture.crop(box).tobytes()
def changed(before, after, *boxes):
    """Exactly these parts changed, and no other."""
    for box in (CLOCK, HALF, DATE, CORNER, ONE, TWO, THREE, FOUR, FIVE, SIX):
        assert (part(before, box) != part(after, box)) == (box in boxes), f'{box} should {"" if box in boxes else "not "}have changed'
def colours(picture, box): return {c for _, c in picture.crop(box).convert('RGB').getcolors()}


def looks(shots, pbw):
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.counted(6214)
        w.install(pbw); first = w.shot('first')
        # What the phone says, and what it should never say.
        w.send(PANELS='spdazb'); normal = w.until('battery', first, SIX)
        w.send(PANELS='sp'); w.until('again', normal)
        w.tell(QemuBattery(percent=20, charging=False)); low = w.until('low', normal, SIX)
        assert YELLOW in colours(low, SIX), 'low power should be yellow'
        w.tell(QemuBattery(percent=20, charging=True)); charging = w.until('charging', low, SIX)
        assert YELLOW not in colours(charging, SIX)
        w.tell(QemuBattery(percent=100, charging=False)); w.until('full', charging, SIX)
        w.tell(QemuBattery(percent=80, charging=False)); w.until('again', normal)
        w.tell(QemuTimelinePeek(enabled=True), 1.5); w.shot('timeline')
        w.tell(QemuTimelinePeek(enabled=False), 1.5); w.until('back', normal)
        # Fewer panels: the battery has a row to itself, and the prompt is back. The watch remembers it by itself.
        w.send(PANELS='rwysb-'); fewer = w.shot('fewer'); w.install(pbw); w.until('remembered', fewer)
        w.send(PANELS='ys-b--'); w.counted(0); w.clock(NOW + 13 * 3600 + 51 * 60 + 45); time.sleep(2); evening = w.shot('evening')
        # The minute turns by itself, and at midnight so does the day.
        midnight = w.until('midnight', evening, CLOCK, DATE, ONE, seconds=20)
        w.tell(QemuTimeFormat(is_24_hour=False)); w.clock(NOW + 3 * 3600); afternoon = w.until('afternoon', midnight, CLOCK, DATE, HALF, ONE)
        w.clock(NOW + 7 * 86400 + 14 * 3600 + 20 * 60); w.until('after-midnight', afternoon, CLOCK, DATE, HALF, ONE)
    finally: w.stop()


def pulse(shots, pbw):
    """The watch says a pulse only after a minute of good readings, so this runs beside the rest."""
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.counted(6214)
        w.clock(NOW - 60); w.install(pbw); before = w.shot('pulse-before')
        end = time.time() + 62
        while time.time() < end: w.beat(72); time.sleep(.7)
        # The pulse comes just after the minute, so the face shows it when it is next drawn. The emulator counts its own steps each minute.
        w.counted(6214); w.tell(QemuBattery(percent=70, charging=False)); w.until('normal', before, CLOCK, TWO)
    finally: w.stop()


def main():
    shots = Path(sys.argv[1] if len(sys.argv) > 1 else HERE / 'build/shots'); pbw = next((HERE / 'build').glob('*.pbw')); wrong = []
    def run(test):
        try: test(shots, pbw)
        except BaseException as e: wrong.append(f'{test.__name__}: {e!r}')
    both = [threading.Thread(target=run, args=(t,)) for t in (looks, pulse)]
    for t in both: t.start()
    for t in both: t.join()
    if wrong: raise SystemExit('\n'.join(wrong))
    print('emulator: all passed, pictures in', shots)


if __name__ == '__main__': main()
