"""Launcher UI evidence on a dedicated, disposable Android 14 CI emulator only."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = 'dev.lsiwo.motionfg'
SERIAL = 'emulator-5554'
AVD = 'motionfg-ci'
NAV = ('Home', 'Engine', 'Video', 'Settings')
LAUNCH = 'Enable overlay'


def bounds(node):
    m = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds', ''))
    if not m:
        return None
    x, y, r, b = map(int, m.groups())
    return (x, y, r, b) if x < r and y < b else None


def target(root, label, clickable=False, selected=False):
    parents = {child: parent for parent in root.iter() for child in parent}
    matches = []
    for node in root.iter('node'):
        if node.get('package') != PACKAGE or label not in (node.get('text'), node.get('content-desc')):
            continue
        candidate = node
        if clickable or selected:
            attribute = 'selected' if selected else 'clickable'
            while candidate is not None and candidate.get('package') == PACKAGE and candidate.get(attribute) != 'true':
                candidate = parents.get(candidate)
        if candidate is None or candidate.get('package') != PACKAGE or candidate.get('enabled') != 'true':
            continue
        box = bounds(candidate)
        if box:
            matches.append(box)
    # Prefer the bottom navigation over a same-named heading or shortcut.
    return max(matches, key=lambda b: (b[1], -(b[2]-b[0])*(b[3]-b[1]))) if matches else None


def png_size(data):
    if len(data) < 33 or data[:16] != b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR':
        raise ValueError('Invalid screenshot PNG')
    w, h = struct.unpack('>II', data[16:24])
    if not w or not h:
        raise ValueError('Empty screenshot')
    return w, h


class Probe:
    def __init__(self, out):
        self.out = out
        self.checks = []

    def adb(self, *args, timeout=30, check=True):
        return subprocess.run(['adb', '-s', SERIAL, *args], capture_output=True,
                              timeout=timeout, check=check).stdout

    def shell(self, *args, **kwargs):
        return self.adb('shell', *args, **kwargs).decode('utf-8', 'replace').strip()

    def dump(self):
        remote = '/data/local/tmp/motionfg-launcher.xml'
        self.shell('rm', '-f', remote)
        self.shell('uiautomator', 'dump', remote)
        raw = self.adb('exec-out', 'cat', remote)
        (self.out/'last-ui.xml').write_bytes(raw)
        return ET.fromstring(raw), raw

    def wait(self, labels, clickable=(), orientation=None, selected=None):
        until = time.monotonic()+45
        while time.monotonic() < until:
            try:
                root, raw = self.dump()
                if (all(target(root, s) for s in labels)
                        and all(target(root, s, True) for s in clickable)
                        and (selected is None or target(root, selected, selected=True))):
                    if orientation:
                        w, h = png_size(self.adb('exec-out', 'screencap', '-p'))
                        if (w > h) != (orientation == 'landscape'):
                            time.sleep(.5)
                            continue
                    return root, raw
            except (subprocess.SubprocessError, ET.ParseError):
                pass
            time.sleep(.5)
        raise RuntimeError('Missing expected launcher nodes: '+repr((labels, clickable, orientation, selected)))

    def tap(self, label):
        root, _ = self.wait((), (label,))
        x, y, r, b = target(root, label, True)
        self.shell('input', 'tap', str((x+r)//2), str((y+b)//2))

    def capture(self, name, labels=(), orientation='portrait', page='Home'):
        if page not in ('Home', 'Engine', 'Settings'):
            raise ValueError('Unknown launcher page')
        _, raw = self.wait(labels, tuple(n for n in NAV if n != page)+(LAUNCH,), orientation, selected=page)
        png = self.adb('exec-out', 'screencap', '-p')
        w, h = png_size(png)
        if (w > h) != (orientation == 'landscape'):
            raise RuntimeError('Screenshot orientation changed')
        (self.out/(name+'.png')).write_bytes(png)
        (self.out/(name+'.xml')).write_bytes(raw)
        self.checks.append(dict(name=name, width=w, height=h, sha256=hashlib.sha256(png).hexdigest()))

    def run(self, apk):
        if self.adb('emu', 'avd', 'name').decode().splitlines() != [AVD, 'OK']:
            raise RuntimeError('Not the dedicated CI AVD')
        if self.shell('getprop', 'ro.kernel.qemu') != '1' or self.shell('getprop', 'ro.build.version.sdk') != '34':
            raise RuntimeError('Expected Android 14 emulator')
        if self.shell('pm', 'path', PACKAGE, check=False):
            raise RuntimeError('Expected a clean emulator without MotionFG')
        self.adb('install', '-t', str(apk), timeout=120)
        self.shell('wm', 'size', '720x1280')
        self.shell('wm', 'density', '320')
        self.shell('settings', 'put', 'system', 'accelerometer_rotation', '0')
        self.shell('settings', 'put', 'system', 'user_rotation', '0')
        self.shell('settings', 'put', 'system', 'font_scale', '1.0')
        self.shell('am', 'start', '-W', '-n', PACKAGE+'/.MainActivity')
        self.capture('01-home-dark', ('OUTPUT TARGET',))
        self.tap('Engine')
        self.capture('02-engine-dark', ('Frame generation',), page='Engine')
        self.tap('Settings')
        self.capture('03-settings-dark', ('Access mode',), page='Settings')
        self.tap('Light')
        until = time.monotonic()+15
        while True:
            raw = self.shell('run-as', PACKAGE, 'cat', 'shared_prefs/settings.xml', check=False)
            if raw:
                settings = ET.fromstring(raw)
                if settings.find("int[@name='theme_mode'][@value='1']") is not None:
                    break
            if time.monotonic() >= until:
                raise RuntimeError('Theme preference was not saved')
            time.sleep(.5)
        self.capture('04-settings-light', ('Access mode',), page='Settings')
        self.shell('input', 'keyevent', 'KEYCODE_BACK')
        self.capture('05-home-light', ('OUTPUT TARGET',))
        self.shell('settings', 'put', 'system', 'font_scale', '1.3')
        self.capture('06-home-large-text')
        self.shell('settings', 'put', 'system', 'user_rotation', '1')
        self.capture('07-landscape-large-text', orientation='landscape')
        self.tap('Engine')
        self.capture('08-landscape-engine', orientation='landscape', page='Engine')
        self.tap('Home')
        self.capture('09-landscape-home', orientation='landscape')


def self_test():
    xml = f'''<hierarchy><node package="{PACKAGE}" text="Engine" enabled="true" bounds="[0,0][100,50]"/>
    <node package="{PACKAGE}" clickable="true" enabled="true" bounds="[0,100][100,150]"><node package="{PACKAGE}" text="Engine" enabled="true" bounds="[0,100][100,150]"/></node>
    <node package="other" clickable="true" enabled="true" text="Engine" bounds="[0,200][100,250]"/>
    <node package="{PACKAGE}" clickable="true" enabled="false" text="Engine" bounds="[0,300][100,350]"/></hierarchy>'''
    root = ET.fromstring(xml)
    assert target(root, 'Engine', True) == (0,100,100,150)
    assert target(root, 'Engine') == (0,100,100,150)
    assert target(root, 'Settings', True) is None
    assert bounds(ET.fromstring('<node bounds="[5,5][5,6]"/>')) is None
    assert bounds(ET.fromstring('<node bounds="bad"/>')) is None
    fake = b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR'+struct.pack('>II',720,1280)+b'\0'*9
    assert png_size(fake) == (720,1280)
    for bad in (b'not PNG', fake[:16]+b'\0'*17):
        try: png_size(bad)
        except ValueError: pass
        else: raise AssertionError('Bad screenshot accepted')
    selected_xml = f'''<hierarchy><node package="{PACKAGE}" selected="true" clickable="false" enabled="true" bounds="[0,100][100,150]"><node package="{PACKAGE}" text="Home" enabled="true" bounds="[20,120][80,140]"/></node><node package="{PACKAGE}" clickable="true" selected="false" enabled="true" text="Engine" bounds="[100,100][200,150]"/></hierarchy>'''
    selected_root = ET.fromstring(selected_xml)
    assert target(selected_root, 'Home', selected=True) == (0,100,100,150)
    assert target(selected_root, 'Home', True) is None
    assert target(selected_root, 'Engine', selected=True) is None
    assert target(selected_root, 'Engine', True) == (100,100,200,150)
    assert target(ET.fromstring(selected_xml.replace('enabled="true"', 'enabled="false"')), 'Home', selected=True) is None
    print('LAUNCHER_SMOKE: 13 offline helper checks passed')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--self-test', action='store_true')
    p.add_argument('--ci-emulator', action='store_true')
    p.add_argument('--apk', type=Path)
    p.add_argument('--out', type=Path)
    a = p.parse_args()
    if a.self_test:
        self_test()
    elif a.ci_emulator and a.apk and a.out and a.apk.is_file():
        a.out.mkdir(parents=True, exist_ok=False)
        probe = Probe(a.out)
        report = dict(schema=1, scope='android-14-emulator-launcher-only', apk_sha256=hashlib.sha256(a.apk.read_bytes()).hexdigest(), status='FAIL', release_qualified=False)
        try:
            probe.run(a.apk)
            report['status'] = 'UI_SMOKE_ONLY'
        finally:
            report['screens'] = probe.checks
            (a.out/'report.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    else:
        p.error('Use --self-test or explicit --ci-emulator --apk --out')
