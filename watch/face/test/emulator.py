#!/usr/bin/env python3
"""Shows CLI Face on Pebble's emulator. Each check looks at the part of the screen that should change.

The emulator takes no notice of being told that Bluetooth is off, and doesn't show the colour of the light, so those are only tried on the real watch.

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
cli_watch.APP = uuid.UUID('d1040989-6848-47e9-9a63-9d784db158b7')
cli_watch.CELLS, cli_watch.METERS, cli_watch.WEATHER, cli_watch.ASK, cli_watch.LIGHT = 1, 2, 3, 4, 5
# As src/pkjs/weather.js says it: rain, 26 degrees, UV 10, air 29, 4 tenths of a millimetre, and so on.
WEATHER = '26,61,10,29,4,27,80,12,90,31,22,341,1092'
STEPS, ACTIVE, RESTING_KCAL, KCAL, DISTANCE, SLEEP, DEEP, HEALTH, HEART = 0, 1, 2, 3, 4, 5, 6, 12, 13  # Not in libpebble2, but in pebble-tool's emucontrol.py
# Where things are: left, top, right, bottom. ONE to SIX are the panels.
CLOCK, HALF, DATE = (4, 65, 196, 134), (168, 47, 192, 62), (4, 157, 196, 178)
ONE, TWO, THREE = ((x, 19, right, 43) for x, right in ((3, 92), (97, 144), (149, 197)))
FOUR, FIVE, SIX = ((x, 201, right, 225) for x, right in ((3, 64), (69, 130), (135, 197)))
YELLOW, RED = (255, 255, 0), (255, 0, 0)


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
    for box in (CLOCK, HALF, DATE, ONE, TWO, THREE, FOUR, FIVE, SIX):
        assert (part(before, box) != part(after, box)) == (box in boxes), f'{box} should {"" if box in boxes else "not "}have changed'
def colours(picture, box): return {c for _, c in picture.crop(box).convert('RGB').getcolors()}


def looks(shots, pbw):
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.counted(6214)
        w.install(pbw); first = w.shot('no-weather')
        w.send(WEATHER=WEATHER); rain = w.until('weather', first, ONE, TWO, THREE, SIX); assert RED in colours(rain, THREE), 'much UV should be red'
        w.send(WEATHER='-12,0,1,120,0'); some = w.until('cold', rain, ONE, TWO, THREE, SIX); assert RED not in colours(some, THREE)
        # What it should never be sent.
        w.send(CELLS='tq'); w.until('again', some)
        w.send(WEATHER=WEATHER); w.until('again', rain)
        w.tell(QemuTimelinePeek(enabled=True), 1.5); w.shot('timeline')
        w.tell(QemuTimelinePeek(enabled=False), 1.5); w.until('back', rain)
        # Old weather goes away.
        w.clock(NOW + 4 * 3600 - 3); time.sleep(5); w.counted(6214); w.tell(QemuBattery(percent=70, charging=False)); w.until('old', first, CLOCK)
        w.clock(NOW); w.send(WEATHER=WEATHER); w.until('again', rain)
        w.send(WEATHER=''); w.until('taken-away', first); w.send(WEATHER=WEATHER)
        # Every other panel, with and without meters. The watch remembers it all by itself.
        # The light's colour can't be seen here, but it must be taken and change nothing else.
        for light in (0x80FF80, 0xFFFFFFFF, 0xFFFFFF): w.send(LIGHT=light); w.until('again', rain)
        w.send(CELLS='zkbyxo', METERS=0); w.shot('others')
        w.send(CELLS='kfjhgv', METERS=0); w.shot('more-weather')
        w.send(CELLS='adcrwi', METERS=0); w.shot('more-counted')
        w.send(CELLS='zdaps-', METERS=1); meters = w.shot('meters'); w.install(pbw); w.until('remembered', meters)
        w.send(CELLS='tquyx-', METERS=0); w.clock(NOW + 13 * 3600 + 51 * 60 + 45); time.sleep(2); w.shot('evening')
    finally: w.stop()


def power_and_time(shots, pbw):
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.counted(6214)
        w.install(pbw); w.send(CELLS='zdbpsy', METERS=0); time.sleep(1); normal = w.shot('battery')
        w.tell(QemuBattery(percent=20, charging=False)); low = w.until('low', normal, THREE)
        assert YELLOW in colours(low, THREE), 'low power should be yellow'
        w.tell(QemuBattery(percent=20, charging=True)); charging = w.until('charging', low, THREE); assert YELLOW not in colours(charging, THREE)
        w.tell(QemuBattery(percent=100, charging=False)); full = w.until('full', charging, THREE)
        # Every half hour it asks the phone for the weather.
        while not w.heard.empty(): w.heard.get()
        w.clock(NOW + 21 * 60 + 50); assert w.heard.get(timeout=20) == {cli_watch.ASK: 1}, 'it should ask for the weather'
        w.send(CELLS='---bsy', METERS=0); w.counted(0); w.clock(NOW + 13 * 3600 + 51 * 60 + 45); time.sleep(2); evening = w.shot('late')
        # The minute turns by itself, and at midnight so does the day.
        midnight = w.until('midnight', evening, CLOCK, DATE, SIX, seconds=20)
        w.tell(QemuTimeFormat(is_24_hour=False)); w.clock(NOW + 3 * 3600); afternoon = w.until('afternoon', midnight, CLOCK, HALF, DATE, SIX)
        w.clock(NOW + 7 * 86400 + 14 * 3600 + 20 * 60); w.until('after-midnight', afternoon, CLOCK, HALF, DATE, SIX)
    finally: w.stop()


def pulse(shots, pbw):
    """The watch says a pulse only after a minute of good readings, so this runs beside the rest."""
    w = Face(shots)
    try:
        w.tell(QemuTimeFormat(is_24_hour=True)); w.tell(QemuBattery(percent=80, charging=False)); w.counted(6214)
        w.clock(NOW - 60); w.install(pbw); w.send(WEATHER=WEATHER); time.sleep(.5); before = w.shot('pulse-before')
        end = time.time() + 62
        while time.time() < end: w.beat(72); time.sleep(.7)
        # The pulse comes just after the minute, so the face shows it when it is next drawn. The emulator counts its own steps each minute.
        w.counted(6214); w.tell(QemuBattery(percent=70, charging=False)); w.until('normal', before, CLOCK, FOUR)
        w.send(CELLS='tqupsi', METERS=1); time.sleep(.5); w.shot('normal-meters')
    finally: w.stop()


def main():
    shots = Path(sys.argv[1] if len(sys.argv) > 1 else HERE / 'build/shots'); pbw = next((HERE / 'build').glob('*.pbw')); wrong = []
    def run(test):
        try: test(shots, pbw)
        except BaseException as e: wrong.append(f'{test.__name__}: {e!r}')
    all_three = [threading.Thread(target=run, args=(t,)) for t in (looks, power_and_time, pulse)]
    for t in all_three: t.start()
    for t in all_three: t.join()
    if wrong: raise SystemExit('\n'.join(wrong))
    print('emulator: all passed, pictures in', shots)


if __name__ == '__main__': main()
