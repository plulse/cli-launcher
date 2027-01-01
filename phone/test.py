#!/usr/bin/env python3
"""Uses the launcher on a virtual phone the way a person would:  python3 phone/test.py <apk> <pretend pebble apk> [only these parts, such as: alarms watch, or: first, or: second]
It covers what the other tests can't, because it needs a real Android: alarms with the screen off, the
hourly check of the notes file, the palace and its backup, a restart, the clock's time zone, marking a missed day, large text, CLI Watch through another app and what is left after a crash.
Pictures go to phone/shots. Everything on the phone is made up."""
import json, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from pathlib import Path

APP = 'local.clilauncher'
ADB = os.path.join(os.environ['ANDROID_HOME'], 'platform-tools', 'adb')
SHOTS = Path(__file__).parent / 'shots'
FILE = '/sdcard/Download/cli-notes.json'
PALACE = '/sdcard/Download/cli-palace.json'

def adb(*a, ok=True):
    r = subprocess.run([ADB, *a], capture_output=True, text=True, timeout=120)
    if ok and r.returncode: raise AssertionError(f'{a}: {r.stdout}{r.stderr}')
    return r.stdout
def sh(c, ok=True): return adb('shell', c, ok=ok)

def nodes():
    for _ in range(5):
        x = adb('exec-out', 'uiautomator dump /dev/tty', ok=False)
        if '</hierarchy>' in x: break
        time.sleep(1)
    return [(n, *map(int, re.findall(r'-?\d+', n.get('bounds')))) for n in ET.fromstring(x[x.index('<?xml'):x.index('</hierarchy>') + 12]).iter('node')]
def screen():
    """Everything on the screen, as (text, x, y)."""
    out = []
    for n, a, b, c, d in nodes():
        for t in {n.get('text'), n.get('content-desc')}:
            if t: out.append((t, (a + c) // 2, (b + d) // 2))
    return out

def wait(what, f, seconds=20):
    end = time.time() + seconds
    while True:
        v = f()
        if v: return v
        if time.time() > end:
            raise AssertionError(f'{what}. On the screen: {[t for t, _, _ in screen()]}')
        time.sleep(1)
def see(t, seconds=20): return wait(f'"{t}" was not shown', lambda: next((n for n in screen() if t.lower() in n[0].lower()), None), seconds)
def scroll(t):
    """Scrolls down each list on the screen, as a person would, until something with this text shows. Gives back where it is, or None."""
    for a, b, c, d in [p[1:] for p in nodes() if p[0].get('scrollable') == 'true' and p[0].get('class', '').endswith(('.ScrollView', '.ListView', '.RecyclerView'))]:
        old = None
        for _ in range(12):
            now = screen(); found = next((n for n in now if t.lower() in n[0].lower()), None)
            if found: print(f'    scrolled to {t}', flush=True); return found
            if now == old: break
            # Slowly, so that it stops where the finger does.
            old = now; sh(f'input swipe {(a + c) // 2} {d - (d - b) // 5} {(a + c) // 2} {b + (d - b) // 5} 800'); time.sleep(1)
def tap(t, seconds=20):
    """Taps what has this text. If it isn't there after a few seconds, it may be further down."""
    try: _, x, y = see(t, min(seconds, 6))
    except AssertionError: _, x, y = scroll(t) or see(t, seconds)
    sh(f'input tap {x} {y}'); time.sleep(1)
def shot(name):
    SHOTS.mkdir(exist_ok=True)
    # From outside the phone, because its own screencap crashes on emulator 37.3.
    adb('emu', 'screenrecord', 'screenshot', str((SHOTS / f'{name}.png').absolute()), ok=False)

def home(): sh('input keyevent HOME'); time.sleep(1)
def run(q):
    home(); tap('app or command'); sh("input text '%s'" % q.replace(' ', '%s')); sh('input keyevent ENTER'); time.sleep(1)
def ask(q, answer):
    """Types a command and waits for its answer. A phone that is still busy can miss the typing, so it is typed once more, and what was there instead is printed."""
    run(q)
    if not any(answer in t for t, _, _ in screen()):
        print(f'    typed again: {q}. On the screen: {[t for t, _, _ in screen()]}', flush=True); shot('typed-again'); run(q); see(answer)
def notified(t): return t in sh('dumpsys notification --noredact | grep -F "android.title="', ok=False)
def made(n):
    """When Android first got the launcher's notification with this number. Changing one leaves that alone, taking it away and putting it back doesn't."""
    m = re.search(rf'NotificationRecord\([^\n]*pkg={APP} [^\n]* id={n} .*?mCreationTimeMs=(\d+)', sh('dumpsys notification --noredact', ok=False), re.S); return m and m[1]
def off(): sh('input keyevent SLEEP')
def on(): sh('input keyevent WAKEUP'); sh('wm dismiss-keyguard'); time.sleep(1)
def dues():
    """When the launcher's next alarm for a task is set, in milliseconds."""
    d = sh('dumpsys alarm'); return sorted({int(m) for m in re.findall(r'\bAlarm\{\S+ type 0 origWhen (\d+) [^}]*local\.clilauncher\}\s+tag=\S*DueReceiver', d)})

def install(apk, pebble):
    """install it and make it the home screen"""
    adb('install', '-r', '-g', apk); adb('install', '-r', pebble)
    # Android saves a picture of an app that is left, and that can crash emulator 37.3. The owner of a phone can forbid it.
    sh('dpm set-device-owner local.pretendpebble/.Owner'); told('owner', lambda d: d['pictures'] is False)
    sh(f'cmd role add-role-holder android.app.role.HOME {APP}')
    sh('settings put global auto_time_zone 0; settings put system screen_off_timeout 600000; settings put secure immersive_mode_confirmations confirmed; settings put global window_animation_scale 0; settings put global transition_animation_scale 0')
    home(); see('app or command'); assert APP in sh('dumpsys activity activities | grep -m1 -i resumedactivity'); shot('home')
    global started; started = int(sh('date +%s'))

def press_on(title, key):
    """Presses a button of a notification, which may have to be opened first."""
    for _ in range(4):
        l = screen(); k = next((n for n in l if n[0].lower() == key), None)
        if k: sh(f'input tap {k[1]} {k[2]}'); time.sleep(1); return
        t = next((n for n in l if title in n[0]), None); e = [n for n in l if n[0] == 'Expand']
        if t and e: _, x, y = min(e, key=lambda n: abs(n[2] - t[2])); sh(f'input tap {x} {y}')
        time.sleep(1)
    raise AssertionError(f'{title} has no {key}. On the screen: {[t for t, _, _ in screen()]}')

def alarms():
    """a task and the morning check ring with the screen off, and the check comes back after a swipe until it is checked"""
    title = 'Check your tasks'
    # Both for the same minute, the first with time left to type them, so there is only one wait.
    at = sh('date -d @$(($(date +%s) + 105)) +%H:%M').strip()
    run(f'check {at}'); see('morning check at'); assert not notified(title), 'it came at once'
    run(f'remind {at} tea'); see(': tea'); assert dues(), sh('dumpsys alarm | grep -B1 -A3 DueReceiver'); off()
    wait('they did not both ring', lambda: notified('tea') and notified(title), 150); on()
    sh('cmd statusbar expand-notifications'); see('tea'); shot('notification'); press_on('tea', 'done')
    wait('it was still there after done', lambda: not notified('tea')); assert notified(title), 'done on one took both away'
    see(title); time.sleep(1); shot('morning'); _, _, y = see(title)
    # Most of the way across, and again if it springs back, because a busy phone can miss a swipe.
    first = made(3)
    def swiped(): sh(f'input swipe 150 {y} 1060 {y} 300'); time.sleep(3); return made(3) not in (None, first)
    try: wait('it was not swiped away and put back', swiped, 30)
    except AssertionError as e: raise AssertionError(f'{first}, then {made(3)}. ' + sh('logcat -b events -d | grep notification_cancel | tail -5', ok=False) + str(e))
    time.sleep(2); assert notified(title), 'a swipe took it away'; see(title); shot('morning-swiped')
    press_on(title, 'checked'); wait('it was still there after checked', lambda: not notified(title)); sh('cmd statusbar collapse')
    run('check 7am'); run('done'); see('[x] tea'); shot('done')

def zone():
    """a due time follows the time zone"""
    sh('cmd alarm set-timezone Australia/Brisbane'); run('task toolbox tomorrow 2pm'); before = wait('no alarm', dues)[0]
    sh('cmd alarm set-timezone Asia/Tokyo'); wait('the alarm did not move', lambda: dues() == [before + 3600_000], 30)
    sh('cmd alarm set-timezone Australia/Brisbane'); wait('the alarm did not move back', lambda: dues() == [before], 30)

def missed():
    """a task that was forgotten can be marked as done yesterday, with a command and in the task list"""
    ask('task sweep every day', 'task added: sweep'); ask('did sweep yesterday', 'done yesterday')
    # Held in the list, where each day is a button that says whether it was done.
    run('tasks'); _, x, y = see('[ ] sweep'); sh(f'input swipe {x} {y} {x} {y} 1000'); tap('did')
    def day(t): return lambda: next((n for n in screen() if n[0] == t), None)
    wait('yesterday was not marked', day('done yesterday')); shot('missed-days'); tap('done yesterday')
    _, x, y = wait('it was not taken back', day('not done yesterday')); sh(f'input tap {x} {y}'); wait('it was not marked again', day('done yesterday'))
    run('done yesterday'); see('[x] sweep'); shot('missed-done')

def file():
    """the notes are kept in a file"""
    run('options notes'); tap('new file'); see('save'); shot('picker'); tap('save'); see('saved, checked', 60); shot('saved')
    assert {i['text'] for i in json.loads(sh(f'cat {FILE}'))['items']} >= {'toolbox'} | ({'tea'} if alarms in PARTS else set()), sh(f'cat {FILE}')

def computer():
    """a change from the computer rings with the screen off"""
    # From the home screen, because leaving another app can crash the virtual phone.
    notes = json.loads(sh(f'cat {FILE}')); home(); off()
    # The launcher stays quiet about what was due before it was first opened, and a task is due at the start of a minute.
    while int(sh('date +%s')) // 60 == started // 60: time.sleep(1)
    now = int(sh('date +%s')); due = sh(f'date -d @{now - now % 60} +%Y-%m-%dT%H:%M').strip()
    notes['items'].append(dict(id='from-the-computer', kind='task', text='order plate', done=False, made=notes['items'][-1]['made'] + 1, changed=(now - 600) * 1000, deleted=False, due=due))
    Path('notes.json').write_text(json.dumps(notes)); adb('push', 'notes.json', '/data/local/tmp/notes.json'); sh(f'cat /data/local/tmp/notes.json > {FILE}'); assert not notified('order plate')
    # Asked again every few seconds, because a check can meet the launcher in the middle of reading the older file.
    said = []
    def found():
        said.append(sh(f'cmd jobscheduler run -f {APP} 1', ok=False).strip()); end = time.time() + 10
        while time.time() < end:
            if notified('order plate'): return True
            time.sleep(1)
    try: wait('the hourly check did not find it', found, 60)
    except AssertionError as e: raise AssertionError(f'{e} The checks: {said}. In the file: {"order plate" in sh(f"cat {FILE}")}')
    # Left locked, the next part finds the lock screen.
    on()

def palace():
    """the palace opens from the prompt, keeps what is placed and hung up, and backs itself up when it is left"""
    def say(q, answer): tap('go, place, dig'); sh("input text '%s'" % q.replace(' ', '%s')); sh('input keyevent ENTER'); see(answer)
    # What the switch in Android's settings does, for the street of folders.
    sh(f'appops set {APP} MANAGE_EXTERNAL_STORAGE allow')
    run('palace'); shot('palace-fall'); see('workshop'); shot('palace')
    say('backup', 'new file'); tap('new file'); see('save'); tap('save'); see('saved, checked', 60)
    say('place anvil the gate code', 'the gate code'); shot('palace-placed')
    say('wall', 'use the sample'); tap('use the sample'); see('whole wall'); time.sleep(1); shot('palace-wall'); say('files', 'the street'); time.sleep(1); shot('palace-street'); home(); see('app or command')
    wait('leaving did not back it up', lambda: all(t in sh(f'cat {PALACE}') for t in ('the gate code', 'hills')), 30)
    run('palace'); see('workshop'); say('find gate', 'the gate code'); home()

def told(what, f=lambda d: True, seconds=20):
    """The latest thing the pretend Pebble app was told that fits."""
    def look():
        l = [json.loads(m) for m in re.findall(r'PretendPebble: (\{.*\})', sh('logcat -d -s PretendPebble:I', ok=False))]
        return next((d for d in reversed(l) if d['what'] == what and f(d)), None)
    try: return wait(f'the pretend Pebble app has no {what} like that', look, seconds)
    except AssertionError as e: raise AssertionError(f'{e} Its log: ' + sh('logcat -d -s PretendPebble:I | tail -5', ok=False))
def press(what, extras=''): sh('logcat -c'); sh(f'am broadcast -n local.pretendpebble/.Hand -a {what} {extras}')
def watch():
    """CLI Watch gets tasks and ticks them through another app"""
    ask('task weld gate today', 'task added: weld gate'); ask('task plan job tomorrow 9am', 'task added: plan job')
    sh('logcat -c'); run('options watch'); tap('turn on'); see('on, with'); shot('watch'); told('pin', lambda d: d['title'] == 'plan job')
    press('open'); told('answer', lambda d: d['is'] == 'true'); lines = told('message', lambda d: 'weld gate' in d['data'].get('8', ''))['data']['8'].split('\n')
    task = next(l.split('\t') for l in lines if 'weld gate' in l); assert task[0] == 'T' and task[2] == '', lines
    # With the screen off, as it is in a pocket.
    off(); press('send', f'--ei 1 2 --es 3 {task[1]} --ei 4 1'); told('answer', lambda d: 'Ack' in d['is'])
    told('message', lambda d: re.search(r'T\t\w+\td\t\t?weld gate', d['data'].get('8', '')))
    press('send', '--ei 1 3 --ei 5 10'); told('message', lambda d: int(d['data'].get('6', 0)) > time.time() + 500); press('send', '--ei 1 3 --ei 5 0'); told('message', lambda d: d['data'].get('6') == '0')
    press('send', "--ei 1 4 --es 7 'wifi off'"); told('answer', lambda d: 'Nack' in d['is'])
    press('send', "--ei 1 5 --es 3 s1 --es 10 'Note the gate is locked.'"); told('message', lambda d: d['data'].get('10') == 'note saved: the gate is locked')
    press('send', "--ei 1 5 --es 3 s2 --es 10 'Call nobody'"); offers = told('message', lambda d: 'Keep it?' in d['data'].get('10', ''))['data']['8']; assert offers.startswith('O\ts2.0\tadd as a task'), offers
    press('send', '--ei 1 6 --es 3 s2.0'); told('message', lambda d: d['data'].get('10') == 'task added: Call nobody')
    # A text with the screen off. The number is one that is kept free for films and tests.
    for p in ('READ_CONTACTS', 'CALL_PHONE', 'SEND_SMS'): sh(f'pm grant {APP} android.permission.{p}')
    press('send', "--ei 1 5 --es 3 s3 --es 10 'Text 0491 570 006 the gate is locked'"); offers = told('message', lambda d: 'to?' in d['data'].get('10', ''))['data']['8']; assert offers == 'O\ts3.0\t0491570006\n', offers
    assert 'gate is locked' not in sh('content query --uri content://sms', ok=False), 'texted before anyone was picked'
    press('send', '--ei 1 6 --es 3 s3.0'); told('message', lambda d: d['data'].get('10') == 'sent to 0491570006: the gate is locked', 30)
    on(); press('close'); run('done'); see('[x] weld gate')
    run('options watch'); sh('logcat -c'); tap('turn off'); told('unpin'); see('turn on')

def restart():
    """everything is still there after a restart"""
    adb('reboot'); time.sleep(5); adb('wait-for-device'); wait('it did not start again', lambda: sh('getprop sys.boot_completed', ok=False).strip() == '1', 240)
    time.sleep(10); on(); home(); see('app or command', 60); assert wait('no alarm after the restart', dues, 30)
    assert 'NotesJob' in sh(f'dumpsys jobscheduler {APP}'), 'the hourly check is not set'
    run('search toolbox'); see('[ ] toolbox'); shot('search')

def crash():
    """a crash is in the log"""
    sh(f'am crash {APP}'); time.sleep(4)
    # Android forgets which home app was chosen when it crashes, and asks again. This is the answer.
    wait('the home app could not be set', lambda: 'Success' in sh(f'cmd package set-home-activity {APP}/.MainActivity', ok=False), 60)
    sh('input keyevent HOME', ok=False); see('app or command', 90)
    run('log'); see('stopped: '); shot('log')

def large():
    """everything can still be reached when Android's text is large"""
    try:
        sh('settings put system font_scale 1.5'); time.sleep(3); run('options'); see('options, version')
        assert not any('licences' in t for t, _, _ in screen()), 'it all fits, so nothing has to be scrolled to'
        tap('licences'); shot('large'); tap('kermit'); see('Touchlab')
    finally: sh('settings put system font_scale 1.0'); time.sleep(3)

def ring():
    """a call spoken to CLI Watch while the screen is off"""
    run('options watch'); tap('turn on'); see('on, with')
    for p in ('READ_CONTACTS', 'CALL_PHONE', 'SEND_SMS'): sh(f'pm grant {APP} android.permission.{p}')
    press('open'); told('message'); off()
    press('send', "--ei 1 5 --es 3 r1 --es 10 'Call 0491 570 006'"); offers = told('message', lambda d: d['data'].get('10') == 'Call?')['data']['8']; assert offers.startswith('O\tr1.0\t0491570006\n'), offers
    calls = lambda: re.findall(r'mCallState=([12])', sh('dumpsys telephony.registry')); assert not calls(), 'called before anyone was picked'
    press('send', '--ei 1 6 --es 3 r1.0'); told('message', lambda d: d['data'].get('10') == 'calling 0491570006'); wait('there is no call', calls); time.sleep(3); shot('watch-call')
    sh('input keyevent ENDCALL'); wait('the call goes on', lambda: not calls()); on(); home(); see('app or command')

def leave():
    """apps are left 40 times"""
    pid = sh('pidof system_server').strip(); n = 0
    for i in range(40):
        for a in ('android.settings.SETTINGS', 'android.intent.action.DIAL'): sh(f'am start -a {a}', ok=False); time.sleep(1.2); sh('input keyevent HOME', ok=False); time.sleep(.8); n += 1
        now = sh('pidof system_server', ok=False).strip()
        if now != pid: raise Exception(f'Android crashed after {n} apps were left')
    print(f'    left {n} times', flush=True)

PARTS = [install, leave, alarms, zone, missed, file, palace, computer, large, watch, restart, crash, ring]
# GitHub runs each half on its own virtual phone at the same time. Both need install, and they should take about as long.
HALVES = {'first': [alarms, missed, watch, crash, ring, leave], 'second': [zone, file, palace, computer, large, restart]}
assert sorted(f.__name__ for f in [install, *HALVES['first'], *HALVES['second']]) == sorted(f.__name__ for f in PARTS), 'each part has to be in one half'
# What some of them use from an earlier one.
NEEDS = {file: [zone], computer: [zone, file], restart: [zone]}

def choose(names):
    names = [n for name in names for n in ([f.__name__ for f in HALVES[name]] if name in HALVES else [name])]
    known = {f.__name__: f for f in PARTS}; wrong = [n for n in names if n not in known]
    if wrong: sys.exit(f'There is no part {", ".join(wrong)}. There are: {", ".join(known)}')
    wanted = {install} | {g for n in names for g in [known[n], *NEEDS.get(known[n], [])]}
    PARTS[:] = [f for f in PARTS if f in wanted]; print('Only', *(f.__name__ for f in PARTS))

def main(apk, pebble, *names):
    failed = []
    if names: choose(names)
    for f in PARTS:
        a = [apk, pebble] if f is install else []; name = f.__doc__; start = time.time()
        try: f(*a); print(f'[x] {name}, {time.time() - start:.0f} s', flush=True)
        # Each part starts from the home screen, so the rest can still be tried.
        except Exception as e: failed.append(name); shot(f'failed-{len(failed)}'); print(f'[ ] {name}\n    {str(e)[:6000]}', flush=True); sh('input keyevent WAKEUP; wm dismiss-keyguard; cmd statusbar collapse', ok=False)
        if f is install and failed: break
    if failed: print(sh('logcat -b crash -d | grep -E "FATAL|Process: |Abort message|Fatal signal" | tail -20', ok=False)); print(sh(f'dumpsys jobscheduler {APP} | head -60', ok=False)); print([(f.name, f.stat().st_size) for f in SHOTS.glob('*.png')]); print(sh('logcat -d -t 4000 | grep -E "FATAL|AndroidRuntime|clilauncher" | tail -40', ok=False)); sys.exit(f'{len(failed)} did not work.')
    print('All of it works.' if not names else 'Those parts work.', 'Pictures:', *(f'{f.name} {f.stat().st_size // 1024} KB' for f in sorted(SHOTS.glob('*.png'))))

if __name__ == '__main__': main(*sys.argv[1:])
