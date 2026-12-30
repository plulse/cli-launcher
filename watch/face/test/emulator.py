#!/usr/bin/env python3
"""Shows CLI Face on Pebble's emulator. Each check looks at the part of the screen that should change.

The emulator takes no notice of being told that Bluetooth is off, so "no phone" is only tried on the real watch.

  ~/.local/share/uv/tools/pebble-tool/bin/python test/emulator.py [folder for the pictures]
"""
import importlib.util, struct, sys, threading, time
from pathlib import Path

from libpebble2.communication.transports.qemu import MessageTargetQemu
from libpebble2.communication.transports.qemu.protocol import QemuBattery, QemuTimeFormat, QemuTimelinePeek
from libpebble2.protocol.system import SetUTC, TimeMessage

HERE = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location('cli_watch', HERE.parent / 'test/emulator.py')
cli_watch = importlib.util.module_from_spec(spec); spec.loader.exec_module(cli_watch)
NOW, UTC = cli_watch.NOW, cli_watch.UTC  # Wednesday 4 March 2026, 10:08
STEPS, HEALTH, HEART = 0, 12, 13  # Not in libpebble2, but in pebble-tool's emucontrol.py
# Where things are: left, top, right, bottom.
CLOCK, DATE, HALF, STEP_ROW, PULSE_ROW, POWER_ROW, PROMPT = (0, 36, 200, 92), (0, 96, 130, 126), (150, 96, 200, 126), (56, 131, 200, 150), (56, 152, 200, 171), (56, 173, 200, 192), (0, 196, 200, 220)
YELLOW = (255, 255, 85)


class Face(cli_watch.Watch):
    def tell(self, packet, seconds=.7): self.pebble.transport.send_packet(packet, target=MessageTargetQemu()); time.sleep(seconds)
    def health(self, protocol, data): self.pebble.transport.send_packet(data, target=MessageTargetQemu(protocol=protocol, raw=True))
    def steps(self, count): self.health(HEALTH, struct.pack('>Bi', STEPS, count))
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
    for box in (CLOCK, DATE, HALF, STEP_ROW, PULSE_ROW, POWER_ROW, PROMPT):
        assert (part(before, box) != part(after, box)) == (box in boxes), f'{box} should {"" if box in boxes else "not "}have changed'
def colours(picture, box): return {c for _, c in picture.crop(box).convert('RGB').getcolors()}


def looks(shots, pbw):
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.steps(6214)
        w.install(pbw); normal = w.shot('no-pulse')
        w.tell(QemuBattery(percent=20, charging=False)); low = w.until('low', normal, POWER_ROW)
        assert YELLOW in colours(low, POWER_ROW), 'low power should be yellow'
        w.tell(QemuBattery(percent=20, charging=True)); assert YELLOW not in colours(charging := w.until('charging', low, POWER_ROW), POWER_ROW)
        w.tell(QemuBattery(percent=100, charging=False)); w.until('full', charging, POWER_ROW)
        w.tell(QemuBattery(percent=80, charging=False)); w.until('again', normal)
        w.tell(QemuTimelinePeek(enabled=True), 1.5); w.shot('timeline')
        w.tell(QemuTimelinePeek(enabled=False), 1.5); w.until('back', normal)
        # The minute turns by itself, and at midnight so does the day.
        w.steps(0); w.clock(NOW + 13 * 3600 + 51 * 60 + 48); evening = w.until('evening', normal, CLOCK, STEP_ROW)
        midnight = w.until('midnight', evening, CLOCK, DATE, seconds=20)
        w.tell(QemuTimeFormat(is_24_hour=False)); w.clock(NOW + 3 * 3600); afternoon = w.until('afternoon', midnight, CLOCK, DATE, HALF)
        w.clock(NOW + 7 * 86400 + 14 * 3600 + 20 * 60); w.until('after-midnight', afternoon, CLOCK, DATE, HALF)
    finally: w.stop()


def pulse(shots, pbw):
    """The watch says a pulse only after a minute of good readings, so this runs beside the rest."""
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.steps(6214)
        w.clock(NOW - 60); w.install(pbw); before = w.shot('pulse-before')
        end = time.time() + 62
        while time.time() < end: w.beat(72); time.sleep(.7)
        # The pulse comes just after the minute, so the face shows it when it is next drawn. The emulator counts its own steps each minute.
        w.steps(6214); w.tell(QemuBattery(percent=70, charging=False)); w.until('normal', before, CLOCK, PULSE_ROW, POWER_ROW)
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
