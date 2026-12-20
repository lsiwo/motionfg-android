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

PACKAGE = 'dev.lsiwo.motionfg.alpha'
# The suffix changes the application ID, not the Java/Kotlin class namespace.
LAUNCHER = PACKAGE+'/dev.lsiwo.motionfg.MainActivity'
SERIAL = 'emulator-5554'
AVD = 'motionfg-ci'
NAV = ('Home', 'Engine', 'Video', 'Settings')
LAUNCH = 'Enable overlay'
RU_NAV = ('Главная', 'Движок', 'Видео', 'Настройки')
RU_LAUNCH = 'Разрешить вывод'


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


def accessible_label(node):
    own = (node.get('text') or '').strip() or (node.get('content-desc') or '').strip()
    if own:
        return own
    labels = []
    for child in node.iter('node'):
        if child is node:
            continue
        label = (child.get('text') or '').strip() or (child.get('content-desc') or '').strip()
        if label and label not in labels:
            labels.append(label)
    return ' / '.join(labels)


def accessibility_snapshot(root):
    controls = []
    failures = []
    for node in root.iter('node'):
        if node.get('package') != PACKAGE or node.get('enabled') != 'true':
            continue
        clickable = node.get('clickable') == 'true'
        focusable = node.get('focusable') == 'true'
        if not (clickable or focusable):
            continue
        label = accessible_label(node)
        box = bounds(node)
        if not label:
            failures.append('unnamed actionable node: '+(node.get('class') or 'unknown class'))
        if clickable and box is None:
            failures.append('clickable node has no valid bounds: '+(label or 'unnamed'))
        controls.append({
            'label': label,
            'class': node.get('class', ''),
            'clickable': clickable,
            'focusable': focusable,
            'selected': node.get('selected') == 'true',
            'checked': node.get('checked') == 'true',
            'bounds': list(box) if box else None,
        })
    if failures:
        raise RuntimeError('Accessibility node audit failed: '+ '; '.join(failures))
    return {'actionable_node_count': len(controls), 'controls': controls}


def png_size(data):
    if len(data) < 33 or data[:16] != b'\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR':
        raise ValueError('Invalid screenshot PNG')
    w, h = struct.unpack('>II', data[16:24])
    if not w or not h:
        raise ValueError('Empty screenshot')
    return w, h


def orientation_matches(root, dimensions, orientation):
    w, h = dimensions
    return ((root.get('rotation') in ('1', '3') and w > h) if orientation == 'landscape'
            else (root.get('rotation') in ('0', '2') and h > w))


class Probe:
    def __init__(self, out):
        self.out = out
        self.checks = []
        self.accessibility = []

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

    def wait(self, labels, clickable=(), orientation=None, selected=None, min_launch_height=0):
        until = time.monotonic()+45
        while time.monotonic() < until:
            try:
                root, raw = self.dump()
                if (all(target(root, s) for s in labels)
                        and all(target(root, s, True) for s in clickable)
                        and (selected is None or target(root, selected, selected=True))):
                    launch_label = target(root, LAUNCH)
                    if min_launch_height and (not launch_label or launch_label[3]-launch_label[1] < min_launch_height):
                        time.sleep(.5)
                        continue
                    if orientation:
                        dimensions = png_size(self.adb('exec-out', 'screencap', '-p'))
                        if not orientation_matches(root, dimensions, orientation):
                            time.sleep(.5)
                            continue
                    return root, raw
            except (subprocess.SubprocessError, ET.ParseError):
                pass
            time.sleep(.5)
        # Keep concrete diagnostics even when a configuration never takes effect.
        for name, args in (('window-displays.txt', ('dumpsys', 'window', 'displays')),
                           ('activity-config.txt', ('am', 'get-config')),
                           ('user-rotation.txt', ('wm', 'user-rotation'))):
            try:
                (self.out/name).write_text(self.shell(*args), encoding='utf-8')
            except (OSError, subprocess.SubprocessError):
                pass
        try:
            (self.out/'failure-screen.png').write_bytes(self.adb('exec-out', 'screencap', '-p'))
        except (OSError, subprocess.SubprocessError):
            pass
        raise RuntimeError('Missing expected launcher nodes: '+repr((labels, clickable, orientation, selected, min_launch_height)))

    def tap(self, label):
        root, _ = self.wait((), (label,))
        x, y, r, b = target(root, label, True)
        self.shell('input', 'tap', str((x+r)//2), str((y+b)//2))

    def capture(self, name, labels=(), orientation='portrait', page='Home', min_launch_height=0,
                nav=NAV, launch=LAUNCH):
        if page not in (nav[0], nav[1], nav[3]):
            raise ValueError('Unknown launcher page')
        if min_launch_height and launch != LAUNCH:
            raise ValueError('Large-text comparison requires the original English label')
        root, raw = self.wait(labels, tuple(n for n in nav if n != page)+(launch,), orientation, selected=page, min_launch_height=min_launch_height)
        png = self.adb('exec-out', 'screencap', '-p')
        w, h = png_size(png)
        if not orientation_matches(root, (w, h), orientation):
            raise RuntimeError('Screenshot orientation changed')
        (self.out/(name+'.png')).write_bytes(png)
        (self.out/(name+'.xml')).write_bytes(raw)
        self.accessibility.append(dict(name=name, **accessibility_snapshot(root)))
        self.checks.append(dict(name=name, width=w, height=h, rotation=int(root.get('rotation')), sha256=hashlib.sha256(png).hexdigest()))
        return root

    def run(self, apk):
        if self.adb('emu', 'avd', 'name').decode().splitlines() != [AVD, 'OK']:
            raise RuntimeError('Not the dedicated CI AVD')
        if self.shell('getprop', 'ro.kernel.qemu') != '1' or self.shell('getprop', 'ro.build.version.sdk') != '34':
            raise RuntimeError('Expected Android 14 emulator')
        if self.shell('pm', 'path', PACKAGE, check=False):
            raise RuntimeError('Expected a clean emulator without MotionFG')
        self.adb('install', '-t', str(apk), timeout=120)
        if not self.shell('pm', 'path', PACKAGE, check=False).startswith('package:'):
            raise RuntimeError('Expected the MotionFG alpha APK, not the stable application')
        self.shell('wm', 'size', '720x1280')
        self.shell('wm', 'density', '320')
        self.shell('wm', 'fixed-to-user-rotation', 'enabled')
        self.shell('wm', 'user-rotation', 'lock', '0')
        self.shell('settings', 'put', 'system', 'font_scale', '1.0')
        self.shell('am', 'start', '-W', '-n', LAUNCHER)
        self.capture('01-home-dark', ('OUTPUT TARGET',))
        self.tap('Engine')
        self.capture('02-engine-dark', ('Frame generation',), page='Engine')
        self.tap('Settings')
        self.capture('03-settings-dark', ('Appearance',), page='Settings')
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
        self.capture('04-settings-light', ('Appearance',), page='Settings')
        self.shell('input', 'keyevent', 'KEYCODE_BACK')
        normal = self.capture('05-home-light', ('OUTPUT TARGET',))
        normal_label = target(normal, LAUNCH)
        self.shell('settings', 'put', 'system', 'font_scale', '1.3')
        if normal_label is None:
            raise RuntimeError('Missing normal launch label bounds')
        self.capture('06-home-large-text', min_launch_height=normal_label[3]-normal_label[1]+1)
        self.shell('wm', 'user-rotation', 'lock', '1')
        self.capture('07-landscape-large-text', orientation='landscape')
        self.tap('Engine')
        self.capture('08-landscape-engine', orientation='landscape', page='Engine')
        self.tap('Home')
        self.capture('09-landscape-home', orientation='landscape')
        # LocaleManager shell command is restricted here to the disposable API34 AVD.
        # Assert visible localized nodes rather than trusting the command exit status.
        self.shell('wm', 'user-rotation', 'lock', '0')
        self.shell('settings', 'put', 'system', 'font_scale', '1.0')
        self.shell('cmd', 'locale', 'set-app-locales', PACKAGE, '--user', '0', '--locales', 'ru')
        self.shell('am', 'force-stop', PACKAGE)
        self.shell('am', 'start', '-W', '-n', LAUNCHER)
        self.capture('10-home-russian', ('ЦЕЛЕВАЯ ЧАСТОТА',), page=RU_NAV[0], nav=RU_NAV, launch=RU_LAUNCH)
        self.tap(RU_NAV[1])
        self.capture('11-engine-russian', ('Генерация кадров',), page=RU_NAV[1], nav=RU_NAV, launch=RU_LAUNCH)
        self.tap(RU_NAV[3])
        self.capture('12-settings-russian', ('Оформление',), page=RU_NAV[3], nav=RU_NAV, launch=RU_LAUNCH)
        self.shell('input', 'keyevent', 'KEYCODE_BACK')
        self.capture('13-back-russian', ('ЦЕЛЕВАЯ ЧАСТОТА',), page=RU_NAV[0], nav=RU_NAV, launch=RU_LAUNCH)


def self_test():
    assert LAUNCHER == 'dev.lsiwo.motionfg.alpha/dev.lsiwo.motionfg.MainActivity'
    stable = ET.fromstring('<hierarchy><node package="dev.lsiwo.motionfg" text="Engine" enabled="true" clickable="true" bounds="[0,0][100,50]"/></hierarchy>')
    assert target(stable, 'Engine', True) is None
    assert accessibility_snapshot(stable)['actionable_node_count'] == 0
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
    for rotation, dimensions, orientation, expected in (
            ('0', (720,1280), 'portrait', True), ('1', (1280,720), 'landscape', True),
            ('3', (1280,720), 'landscape', True), ('0', (1280,720), 'landscape', False),
            ('1', (720,1280), 'landscape', False), ('2', (720,1280), 'portrait', True),
            ('0', (720,720), 'portrait', False), ('', (1280,720), 'landscape', False)):
        assert orientation_matches(ET.Element('hierarchy', rotation=rotation), dimensions, orientation) == expected
    # Unicode text and content descriptions must work without English fallbacks.
    localized = ET.fromstring(f'<hierarchy><node package="{PACKAGE}" content-desc="{RU_NAV[1]}" enabled="true" clickable="true" bounds="[0,0][100,100]"/></hierarchy>')
    assert target(localized, RU_NAV[1], True) == (0,0,100,100)
    assert target(localized, NAV[1], True) is None
    accessible_fixture = ET.fromstring(f'''<hierarchy>
      <node package="{PACKAGE}" class="android.widget.Button" clickable="true" focusable="true" enabled="true" selected="true" bounds="[0,0][100,50]">
        <node package="{PACKAGE}" text="Start capture" enabled="true" bounds="[5,5][95,45]"/>
      </node>
      <node package="{PACKAGE}" class="android.widget.Switch" clickable="true" focusable="true" enabled="true" checked="true" bounds="[0,60][100,110]" content-desc="Enable overlay"/>
    </hierarchy>''')
    audit = accessibility_snapshot(accessible_fixture)
    assert audit['actionable_node_count'] == 2
    assert audit['controls'][0]['label'] == 'Start capture'
    assert audit['controls'][0]['selected'] is True
    assert audit['controls'][1]['checked'] is True
    missing_name = ET.fromstring(f'<hierarchy><node package="{PACKAGE}" clickable="true" enabled="true" bounds="[0,0][10,10]"/></hierarchy>')
    try:
        accessibility_snapshot(missing_name)
    except RuntimeError as error:
        assert 'unnamed actionable node' in str(error)
    else:
        raise AssertionError('Unnamed actionable node accepted')
    missing_bounds = ET.fromstring(f'<hierarchy><node package="{PACKAGE}" clickable="true" enabled="true" text="Action"/></hierarchy>')
    try:
        accessibility_snapshot(missing_bounds)
    except RuntimeError as error:
        assert 'no valid bounds' in str(error)
    else:
        raise AssertionError('Clickable node without bounds accepted')
    print('LAUNCHER_SMOKE: accessibility-node audit fixtures and offline helper checks passed')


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
            report['accessibility_scope'] = 'uiautomator accessibility-node labels, actionable bounds and exposed selected/checked state; not TalkBack speech certification'
            report['accessibility'] = probe.accessibility
            (a.out/'report.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    else:
        p.error('Use --self-test or explicit --ci-emulator --apk --out')
