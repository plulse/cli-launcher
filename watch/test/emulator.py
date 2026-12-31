#!/usr/bin/env python3
"""Uses CLI Watch on Pebble's emulator, and plays the launcher's part of messages.md.

Needs the Pebble SDK, and the Python that `pebble` runs with:
  ~/.local/share/uv/tools/pebble-tool/bin/python test/emulator.py [folder for the pictures]
"""
import bz2, os, queue, shutil, socket, subprocess, sys, tempfile, threading, time, uuid
from pathlib import Path

from libpebble2.communication import PebbleConnection
from libpebble2.communication.transports.qemu import MessageTargetQemu, QemuTransport
from libpebble2.communication.transports.qemu.protocol import QemuBluetoothConnection, QemuButton
from libpebble2.protocol.apps import AppRunState, AppRunStateStart
from libpebble2.protocol.appmessage import AppMessage, AppMessageACK, AppMessageNACK, AppMessagePush, AppMessageTuple
from libpebble2.protocol.system import SetUTC, TimeMessage
from libpebble2.services.install import AppInstaller
from libpebble2.services.screenshot import Screenshot
from libpebble2.services.voice import SetupResult, TranscriptionResult, VoiceService

HERE = Path(__file__).resolve().parent.parent
APP = uuid.UUID('ef524b80-8723-4fef-86e3-692678ab2369')
KIND, VERSION, ID, DONE, MINUTES, TIMER, COMMAND, LINES, SAID, WORDS = range(1, 11)
HELLO, TICK, SET_TIMER, RUN, SPEAK, CHOOSE, STATE, SAY, HEARD = 1, 2, 3, 4, 5, 6, 10, 11, 12
NOW = 1772582880  # 4 March 2026, 10:08 in Brisbane
UTC, TEXT, NUMBER = 600, AppMessageTuple.Type.CString, AppMessageTuple.Type.Uint
SDK = Path(os.environ.get('PEBBLE_SDK', Path.home() / '.local/share/pebble-sdk/SDKs/current'))


class Voice(VoiceService):
    """libpebble2 stops listening to the watch altogether when sound still comes in after the end of a session, which happens on a slow computer."""
    def _handle_audio_frame(self, session_id, frame_data): pass


class Watch:
    def __init__(self, shots):
        self.shots = Path(shots); self.shots.mkdir(parents=True, exist_ok=True)
        self.heard = queue.Queue(); self.answers = queue.Queue(); self.refuse = False; self.number = 0
        self.folder = Path(tempfile.mkdtemp())
        files = SDK / 'sdk-core/pebble/emery/qemu'
        flash = self.folder / 'flash.bin'
        flash.write_bytes(bz2.decompress((files / 'qemu_spi_flash.bin.bz2').read_bytes()))
        self.log = open(self.folder / 'qemu.txt', 'w')
        with socket.socket() as s: s.bind(('127.0.0.1', 0)); self.port = s.getsockname()[1]
        self.qemu = subprocess.Popen([SDK / 'toolchain/bin/qemu-pebble', '-rtc', 'base=localtime', '-serial', 'null',
            '-serial', f'tcp:127.0.0.1:{self.port},server=on,wait=off', '-serial', 'null', '-kernel', files / 'qemu_micro_flash.bin',
            '-L', SDK / 'toolchain/lib/pc-bios', '-display', 'none', '-machine', 'pebble-emery', '-cpu', 'cortex-m33',
            '-drive', f'if=mtd,format=raw,file={flash}', '-audio', 'driver=none,id=audio0'], stdout=self.log, stderr=self.log)
        self.pebble = self.connect()
        self.pebble.register_endpoint(AppMessage, self.hear)
        self.voice = Voice(self.pebble); self.speech = queue.Queue(); self.voice.register_handler('session_setup', lambda app, how: self.speech.put(app))
        self.voice.register_handler('audio_stop', lambda: self.voice.send_dictation_result(TranscriptionResult.Success, [self.words], APP))
        self.pebble.send_packet(TimeMessage(message=SetUTC(unix_time=NOW, utc_offset=UTC, tz_name='Brisbane')))

    def connect(self):
        """The watch starts in a few seconds. Until then it doesn't answer, so it is asked again."""
        end = time.time() + 60
        while time.time() < end:
            if self.qemu.poll() is not None: raise SystemExit('the emulator stopped:\n' + (self.folder / 'qemu.txt').read_text())
            try:
                p = PebbleConnection(QemuTransport('127.0.0.1', self.port)); p.connect(); p.run_async(); p.fetch_watch_info(); return p
            except Exception as e: why = e; time.sleep(1)
        raise SystemExit(f'the emulated watch never answered: {why!r}')

    def hear(self, packet):
        if isinstance(packet.data, AppMessagePush):
            said = {}
            for t in packet.data.dictionary:
                said[t.key] = bytes(t.data).split(b'\0')[0].decode() if t.type == TEXT else int.from_bytes(t.data, 'little')
            self.heard.put(said)
            self.pebble.send_packet(AppMessage(transaction_id=packet.transaction_id, data=AppMessageNACK() if self.refuse else AppMessageACK()))
        else: self.answers.put(isinstance(packet.data, AppMessageACK))

    def send(self, **what):
        """Sends a message, and waits until the watch has taken it."""
        self.number = self.number % 200 + 1
        keys = globals()
        tuples = [AppMessageTuple(key=keys[k], type=TEXT, data=v.encode() + b'\0') if isinstance(v, str)
                  else AppMessageTuple(key=keys[k], type=NUMBER, data=v.to_bytes(4, 'little')) for k, v in what.items()]
        self.pebble.send_packet(AppMessage(transaction_id=self.number, data=AppMessagePush(uuid=APP, dictionary=tuples)))
        assert self.answers.get(timeout=10), f'the watch refused {what}'
        time.sleep(.4)

    def state(self, lines, timer=0): self.send(KIND=STATE, VERSION=1, TIMER=timer, LINES=lines)

    def expect(self, **what):
        got = self.heard.get(timeout=10); want = {globals()[k]: v for k, v in what.items()}
        assert got == want, f'the watch said {got}, not {want}'

    def speak(self, words, picture=None):
        """Plays the Pebble app's part in turning speech into [words], and accepts them on the watch."""
        app = self.speech.get(timeout=10); assert app == APP, app
        self.words = words.split(' '); self.voice.send_session_setup_result(SetupResult.Success, app); time.sleep(1); self.voice.send_stop_audio()
        # The words appear one after another, and can be accepted once they are all there.
        time.sleep(2 + len(words) / 25)
        if picture: self.shot(picture)
        self.press('Select')

    def spoken(self, words):
        got = self.heard.get(timeout=10); assert got.pop(ID), 'no id'; assert got == {KIND: SPEAK, WORDS: words}, f'the watch said {got}'

    def silent(self, seconds=1):
        time.sleep(seconds); assert self.heard.empty(), f'the watch said {self.heard.get()}'

    def press(self, name, times=1, hold=.12):
        for _ in range(times):
            for state in (QemuButton.Button[name], 0):
                self.pebble.transport.send_packet(QemuButton(state=state), target=MessageTargetQemu()); time.sleep(hold if state else .12)
            time.sleep(.35)

    def bluetooth(self, on): self.pebble.transport.send_packet(QemuBluetoothConnection(connected=on), target=MessageTargetQemu())

    def install(self, pbw): AppInstaller(self.pebble, str(pbw)).install(); time.sleep(1.5)

    def open(self): self.pebble.send_packet(AppRunState(data=AppRunStateStart(uuid=APP))); time.sleep(1.5)

    def shot(self, name):
        from PIL import Image
        rows = Screenshot(self.pebble).grab_image()
        picture = Image.frombytes('RGB', (len(rows[0]) // 3, len(rows)), b''.join(bytes(r) for r in rows))
        picture.resize((picture.width * 2, picture.height * 2), Image.NEAREST).save(self.shots / f'{name}.png')
        return picture

    def stop(self): self.qemu.kill(); self.qemu.wait(); self.log.close(); shutil.rmtree(self.folder)


COMMANDS = 'C\ttorch\nC\ttimer 10\nC\tnext\n'
DAY = (COMMANDS + 'T\t0123456789abcdef\tl\tyesterday\torder 6mm plate\nT\taaaabbbbccccdddd\t\t14:00\tring the galvaniser about the balustrade\n'
       'T\t1111222233334444\t\t\t鋼材を注文\nT\t5555666677778888\td\t\tsweep #shop\nM\t4\n')


def speech(w):
    """Closes CLI Watch and opens it again, now with a launcher that can be spoken to."""
    w.refuse = False; w.press('Back'); time.sleep(1); w.open(); w.expect(KIND=HELLO, VERSION=1)
    w.state('S\n' + DAY); w.shot('speak'); w.press('Select'); w.speak('Add a task to order plate on Friday.', 'dictated'); w.spoken('Add a task to order plate on Friday.')
    w.send(KIND=HEARD, WORDS='task added: order plate, due fri 6 mar', LINES=''); w.shot('spoken'); w.press('Back')
    # Not understood, so it is offered. The first try to choose fails.
    w.press('Select'); w.speak('Call Sam'); w.spoken('Call Sam')
    w.send(KIND=HEARD, WORDS="I can't do that. Keep it?", LINES='O\ta.0\tadd as a task\nO\ta.1\tsave as a note\n'); w.shot('offered')
    w.press('Down'); w.refuse = True; w.press('Select'); w.expect(KIND=CHOOSE, ID='a.1'); time.sleep(.5); w.shot('choose-again')
    w.refuse = False; w.press('Select'); w.expect(KIND=CHOOSE, ID='a.1'); w.send(KIND=HEARD, WORDS='note saved: Call Sam', LINES=''); w.press('Back')
    # A text, with the message above the people it could go to.
    w.press('Select'); w.speak("Text Sam I'm on my way."); w.spoken("Text Sam I'm on my way.")
    w.send(KIND=HEARD, WORDS='Send "I\'m on my way." to?', LINES='O\tt.0\tSam Sample mobile 0491 570 006\nO\tt.1\tSam Sample home 07 5550 0100\n'); w.shot('text'); w.press('Select'); w.expect(KIND=CHOOSE, ID='t.0')
    w.send(KIND=HEARD, WORDS="sent to Sam Sample: I'm on my way.", LINES=''); w.shot('texted'); w.press('Back')
    # What can't be sent is kept, also when the app is closed, and goes out later with the same id.
    long = 'Note ' + ' '.join(['鋼材'] * 60); w.refuse = True; w.press('Select'); w.speak(long); one = w.heard.get(timeout=10); time.sleep(.5); w.shot('unsent')
    assert len(one[WORDS]) > 100 and long.startswith(one[WORDS]), one
    w.press('Back'); time.sleep(1); w.refuse = False; w.open(); w.expect(KIND=HELLO, VERSION=1); w.state('S\n' + DAY); w.shot('kept')
    w.press('Select'); two = w.heard.get(timeout=10); assert one == two, (one, two); time.sleep(.5); w.shot('speak-again')
    w.send(KIND=HEARD, WORDS='Which one is done?', LINES='O\tb.0\tring the galvaniser about the balustrade\nO\tb.1\t鋼材を注文\n'); w.shot('which'); w.press('Back'); w.silent()


def main():
    w = Watch(sys.argv[1] if len(sys.argv) > 1 else HERE / 'build/shots')
    try:
        w.install(next((HERE / 'build').glob('*.pbw')))
        w.expect(KIND=HELLO, VERSION=1); w.shot('asking')
        # Not switched on in the launcher yet. Pressing the row asks again.
        w.refuse = True; w.press('Select'); w.expect(KIND=HELLO, VERSION=1); time.sleep(.5); w.shot('ask-again')
        w.refuse = False; w.press('Select'); w.expect(KIND=HELLO, VERSION=1)
        w.state(DAY); w.shot('today')
        w.press('Select'); w.expect(KIND=TICK, ID='0123456789abcdef', DONE=1)
        w.state(DAY.replace('0123456789abcdef\tl', '0123456789abcdef\td')); w.shot('ticked')
        w.press('Select'); w.expect(KIND=TICK, ID='0123456789abcdef', DONE=0)
        w.press('Down'); w.press('Select', hold=1); w.shot('held'); w.press('Back'); w.silent()
        w.press('Down', 3); w.press('Select'); time.sleep(.6); w.shot('how-long')
        w.press('Select'); w.expect(KIND=SET_TIMER, MINUTES=10)
        w.state(DAY, NOW + 754); time.sleep(.6); w.shot('timer')
        w.press('Select'); w.expect(KIND=SET_TIMER, MINUTES=0); w.state(DAY)
        w.press('Down'); w.press('Select'); w.expect(KIND=RUN, COMMAND='torch')
        w.send(KIND=SAY, SAID='torch on'); w.shot('said')
        w.state(''); w.shot('nothing')
        w.state(COMMANDS + ''.join(f'T\t{i:016d}\tl\t{"when " * 4}\t{"w" * 111}\n' for i in range(24)))  # 3,900 bytes
        w.shot('full')
        w.refuse = True; w.press('Up', 9); w.press('Select'); w.heard.get(timeout=10); time.sleep(.5); w.shot('refused')
        speech(w)
        print('emulator: all passed, pictures in', w.shots)
    finally: w.stop()


if __name__ == '__main__': main()
