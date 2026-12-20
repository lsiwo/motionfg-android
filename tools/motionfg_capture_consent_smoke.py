"""MediaProjection consent denial/retry smoke on the dedicated API 34 CI AVD."""
import argparse
import base64
import binascii
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from motionfg_launcher_smoke import AVD, LAUNCH, LAUNCHER, PACKAGE, Probe, bounds

SETTINGS = 'com.android.settings'
SYSUI = 'com.android.systemui'
PERMISSION = 'com.google.android.permissioncontroller'
NOTIFICATION_PERMISSION = 'android.permission.POST_NOTIFICATIONS'
ACCESS_LABEL = 'Motion FG overlay'
SELECT_LABEL = 'Select game'
PROBE = 'dev.lsiwo.motionfg.qauiprobe/.HierarchyInstrumentation'


def snapshot_result(result):
    status = re.search(rb'(?m)^INSTRUMENTATION_CODE: -1\r?$', result)
    blob = re.search(rb'(?m)^INSTRUMENTATION_RESULT: snapshot=([A-Za-z0-9+/=]+)\r?$', result)
    if not status or not blob or len(blob[1]) > 306000:
        raise ET.ParseError('CI hierarchy instrumentation failed or exceeded byte limit')
    try:
        return base64.b64decode(blob[1], validate=True)
    except binascii.Error as error:
        raise ET.ParseError('Malformed CI hierarchy snapshot') from error


def find_click(root, package, texts=(), ids=()):
    parents = {child: parent for parent in root.iter() for child in parent}
    for node in root.iter('node'):
        if (node.get('package') != package or not
                (node.get('text') in texts or node.get('content-desc') in texts or
                 node.get('resource-id') in ids)):
            continue
        while node is not None and node.get('package') == package:
            if node.get('enabled') == 'true' and node.get('clickable') == 'true':
                if box := bounds(node):
                    return box
            node = parents.get(node)
    return None


class ConsentProbe(Probe):
    def dump(self):
        # Android's shell UI hierarchy dumper suppresses third-party accessibility
        # services while connected. Observe from an independent instrumentation APK
        # with FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES instead.
        result = self.adb('shell', 'am', 'instrument', '-w', '-r', PROBE, timeout=18)
        raw = snapshot_result(result)
        (self.out / 'last-ui.xml').write_bytes(raw)
        return ET.fromstring(raw), raw

    def start_launcher(self):
        # AVD cold starts can stall ActivityManager even after the previous UI
        # screenshot suite passed. Do not turn that into an unhelpful bare timeout.
        command = ('am', 'start', '-W', '-n', LAUNCHER)
        try:
            self.shell(*command, timeout=60)
        except subprocess.TimeoutExpired as error:
            evidence = []
            for label, args in (
                    ('adb-state', ('get-state',)),
                    ('activity', ('shell', 'dumpsys', 'activity', 'activities')),
                    ('process', ('shell', 'pidof', PACKAGE)),
                    ('crashes', ('logcat', '-d', '-t', '300', '-s',
                                 'AndroidRuntime:E', 'ActivityTaskManager:W'))):
                try:
                    raw = self.adb(*args, timeout=8, check=False)
                    path = self.out / ('launcher-timeout-' + label + '.txt')
                    path.write_bytes(raw[-65536:])
                    evidence.append(str(path))
                except (subprocess.SubprocessError, OSError):
                    evidence.append(label + ':unavailable')
            raise RuntimeError(
                'ActivityManager launch timed out on disposable emulator; '
                'diagnostics=' + ','.join(evidence)
            ) from error

    def click_system(self, package, labels, ids=(), seconds=30):
        deadline = time.monotonic() + seconds
        last = None
        while time.monotonic() < deadline:
            try:
                root, _ = self.dump()
                last = root
            except (subprocess.SubprocessError, ET.ParseError):
                continue
            if box := find_click(root, package, labels, ids):
                left, top, right, bottom = box
                self.shell('input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
                return
            time.sleep(.25)
        identifiers = []
        if last is not None:
            identifiers = sorted({n.get('resource-id') for n in last.iter('node')
                                  if n.get('package') == package and n.get('resource-id')})
        raise RuntimeError(f'Missing expected control in {package}: {labels!r}, resources={identifiers!r}')

    def wait_overlay_binding(self):
        component = PACKAGE + '/dev.lsiwo.motionfg.MotionOverlay'
        deadline = time.monotonic() + 25
        while time.monotonic() < deadline:
            enabled = component in self.shell('settings', 'get', 'secure', 'enabled_accessibility_services').split(':')
            # ActivityManager lists running service records separately from Settings' enabled list.
            services = self.shell('dumpsys', 'activity', 'services', PACKAGE)
            running = bool(re.search(r'ServiceRecord[^\n]*MotionOverlay', services))
            if enabled and running:
                print('CAPTURE_QA_OVERLAY_ENABLED_AND_RUNNING', flush=True)
                return
            time.sleep(.5)
        raise RuntimeError(f'Accessibility consent did not activate MotionOverlay (enabled={enabled}, running={running})')

    def snapshot_overlay(self, stage):
        # The CI AVD contains only fixture apps. A running service record is not
        # proof of an accessibility binding; retain both system views and the
        # event timeline at the same transition. Capture no screenshot contents.
        probes = (
            ('enabled', ('shell', 'settings', 'get', 'secure', 'enabled_accessibility_services')),
            ('accessibility', ('shell', 'dumpsys', 'accessibility')),
            ('services', ('shell', 'dumpsys', 'activity', 'services', PACKAGE)),
            ('activities', ('shell', 'dumpsys', 'activity', 'activities')),
            ('pid', ('shell', 'pidof', PACKAGE)),
            ('logcat', ('logcat', '-d', '-s', 'MotionFG:I', 'AndroidRuntime:E')),
        )
        for label, args in probes:
            path = self.out / f'overlay-{stage}-{label}.txt'
            try:
                output = self.adb(*args, timeout=6, check=False)
            except (subprocess.SubprocessError, OSError) as error:
                output = f'diagnostic unavailable: {type(error).__name__}\n'.encode()
            path.write_bytes(output[-65536:])

    def return_from_settings(self, method):
        if method == 'relaunch':
            self.shell('am', 'start', '-W', '--activity-clear-top', '--activity-single-top',
                       '-n', LAUNCHER, timeout=60)
            return
        if method != 'back':
            raise ValueError(f'Unsupported return method: {method}')
        # Model the user's default navigation. Do not inject Back into a
        # permission dialog, the launcher itself, or another application's task.
        for _ in range(5):
            root, _ = self.dump()
            packages = {n.get('package') for n in root.iter('node') if n.get('package')}
            if PACKAGE in packages and SETTINGS not in packages and PERMISSION not in packages:
                return
            if SETTINGS not in packages or PACKAGE in packages or PERMISSION in packages:
                raise RuntimeError(f'Unexpected screen when returning from Settings: {sorted(packages)!r}')
            self.shell('input', 'keyevent', '4')
            time.sleep(.4)
        root, _ = self.dump()
        packages = {n.get('package') for n in root.iter('node') if n.get('package')}
        if PACKAGE not in packages or SETTINGS in packages or PERMISSION in packages:
            raise RuntimeError(f'Back did not return to the alpha launcher: {sorted(packages)!r}')

    def assert_idle(self):
        services = self.shell('dumpsys', 'activity', 'services', PACKAGE)
        if re.search(r'ServiceRecord[^\n]*CaptureService', services):
            raise RuntimeError('CaptureService exists after denying consent')
        if PACKAGE in self.shell('dumpsys', 'media_projection'):
            raise RuntimeError('Projection exists after denying consent')

    def install_consent_fixture(self, apk):
        self.adb('install', '-t', str(apk), timeout=120)
        # On the disposable API 34 AVD isolate the capture test from the
        # unrelated notification prompt. Never grant MediaProjection consent.
        self.shell('pm', 'grant', PACKAGE, NOTIFICATION_PERMISSION)

    def test_denial(self, apk, return_method):
        if self.adb('emu', 'avd', 'name').decode().splitlines() != [AVD, 'OK']:
            raise RuntimeError('Not the dedicated CI AVD')
        if self.shell('getprop', 'ro.kernel.qemu') != '1' or self.shell('getprop', 'ro.build.version.sdk') != '34':
            raise RuntimeError('Expected Android 14 emulator')
        # The launcher smoke rotates the device, changes font scale and sets ru
        # on the app. Purge only this dedicated test app, not any machine settings
        # or system-wide permissions. Reinstall only the exact disposable APK.
        if self.shell('pm', 'path', PACKAGE, check=False).startswith('package:'):
            if self.adb('uninstall', PACKAGE).decode().strip() != 'Success':
                raise RuntimeError('Could not reset the disposable alpha app')
        self.install_consent_fixture(apk)
        self.shell('wm', 'user-rotation', 'lock', '0')
        self.shell('settings', 'put', 'system', 'font_scale', '1.0')
        self.adb('logcat', '-c')
        self.start_launcher()
        self.tap(LAUNCH)
        self.click_system(SETTINGS, (ACCESS_LABEL, 'Motion FG'))
        self.click_system(SETTINGS, ('Use Motion FG overlay', 'Use Motion FG'))
        self.click_system(SETTINGS, ('Allow',), ('android:id/accessibility_permission_enable_allow_button',))
        self.wait_overlay_binding()
        print(f'CAPTURE_QA_RETURN_FROM_SETTINGS method={return_method}', flush=True)
        self.snapshot_overlay('before-return')
        try:
            self.return_from_settings(return_method)
            self.snapshot_overlay('after-return')
            self.wait((), (SELECT_LABEL,))
        except (RuntimeError, subprocess.SubprocessError):
            self.snapshot_overlay('timeout')
            root, _ = self.dump()
            packages = sorted({n.get('package') for n in root.iter('node') if n.get('package')})
            known = {LAUNCH, SELECT_LABEL, 'Stop processing'}
            actions = sorted({n.get('text') for n in root.iter('node')
                              if n.get('package') == PACKAGE and n.get('text') in known})
            pid = self.shell('pidof', PACKAGE, check=False)
            logs = self.adb('logcat', '-d', '-s', 'MotionFG:I', 'AndroidRuntime:E').decode('utf-8', 'replace')
            connections = re.findall(r'(?m)^\S+\s+\S+\s+(\d+)\s+\d+\s+I\s+MotionFG\s*:\s*Accessibility overlay service connected\s*$', logs)
            crashed = bool(re.search(r'Process: '+re.escape(PACKAGE)+r'(?:,|\s|$)', logs))
            raise RuntimeError(f'Launcher not ready: packages={packages!r}, actions={actions!r}, '
                               f'overlayConnectionSeen={bool(connections)}, '
                               f'connectedInLauncherProcess={pid in connections}, alphaCrashLogged={crashed}') from None
        self.assert_idle()
        for attempt in (1, 2):
            self.tap(SELECT_LABEL)
            self.click_system(SYSUI, ('Cancel', 'Don’t allow', "Don't allow"),
                              ('android:id/button2',))
            self.wait((), (SELECT_LABEL,))
            self.assert_idle()
            # Independent confirmation: a second tap brings up a new system prompt
            # after denial instead of reusing any projection token.
            print(f'CAPTURE_CONSENT_DENIED_IDLE attempt={attempt}', flush=True)
        print('ALPHA_API34_CAPTURE_CONSENT_DENIAL_PASS 2 attempts', flush=True)


def self_test():
    sample = ET.fromstring(f'''<hierarchy>
      <node package="{SYSUI}" clickable="true" enabled="true" bounds="[1,2][3,4]">
      <node package="{SYSUI}" text="Cancel" /></node>
      <node package="other" text="Cancel" clickable="true" enabled="true" bounds="[5,6][7,8]" />
    </hierarchy>''')
    assert find_click(sample, SYSUI, ('Cancel',)) == (1, 2, 3, 4)
    assert find_click(sample, SETTINGS, ('Cancel',)) is None
    assert find_click(sample, SYSUI, ('Allow',)) is None
    assert find_click(sample, SYSUI, ('Start now',)) is None
    assert hasattr(ConsentProbe, 'start_launcher')
    doc = b'<hierarchy />'
    valid = b'INSTRUMENTATION_RESULT: snapshot=' + base64.b64encode(doc) + b'\r\nINSTRUMENTATION_CODE: -1\r\n'
    assert snapshot_result(valid) == doc
    for invalid in (b'INSTRUMENTATION_CODE: -1', valid.replace(b': -1', b': 0'),
                    b'INSTRUMENTATION_RESULT: snapshot=abc==\nINSTRUMENTATION_CODE: -1'):
        try:
            snapshot_result(invalid)
        except ET.ParseError:
            continue
        raise AssertionError('Invalid hierarchy arguments must fail closed')

    class FakeNavigation(ConsentProbe):
        def __init__(self, packages):
            self.packages = iter(packages)
            self.commands = []

        def dump(self):
            root = ET.Element('hierarchy')
            for package in next(self.packages):
                ET.SubElement(root, 'node', {'package': package})
            return root, None

        def shell(self, *args, **kwargs):
            self.commands.append(args)

    class FakeInstall(ConsentProbe):
        def __init__(self):
            self.commands = []

        def adb(self, *args, **kwargs):
            self.commands.append(args)

        shell = adb

    fixture = FakeInstall()
    fixture.install_consent_fixture(Path('alpha.apk'))
    assert fixture.commands == [
        ('install', '-t', 'alpha.apk'),
        ('pm', 'grant', PACKAGE, 'android.permission.POST_NOTIFICATIONS'),
    ]
    n = ET.fromstring(f'<hierarchy><node package="{PERMISSION}" '
                      'text="Don’t allow" enabled="true" clickable="true" '
                      'bounds="[1,2][3,4]" /></hierarchy>')
    assert find_click(n, SYSUI, ('Don’t allow',)) is None

    back = FakeNavigation([(SETTINGS,), (PACKAGE, 'com.android.systemui')])
    back.return_from_settings('back')
    assert back.commands == [('input', 'keyevent', '4')]
    relaunch = FakeNavigation([])
    relaunch.return_from_settings('relaunch')
    assert relaunch.commands == [('am', 'start', '-W', '--activity-clear-top',
                                  '--activity-single-top', '-n', LAUNCHER)]
    unexpected = FakeNavigation([(PERMISSION,)])
    try:
        unexpected.return_from_settings('back')
    except RuntimeError:
        assert not unexpected.commands
    else:
        raise AssertionError('Back must not dismiss a permission dialog')
    print('CAPTURE_CONSENT_TEST_HELPERS_PASS')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--self-test', action='store_true')
    mode.add_argument('--ci-emulator', action='store_true')
    parser.add_argument('--out', type=Path)
    parser.add_argument('--apk', type=Path)
    parser.add_argument('--return-method', choices=('back', 'relaunch'), default='relaunch')
    args = parser.parse_args()
    if args.self_test:
        self_test()
    elif args.out is None or args.apk is None or not args.apk.is_file():
        parser.error('--ci-emulator requires --out and --apk')
    else:
        args.out.mkdir(parents=True, exist_ok=False)
        ConsentProbe(args.out).test_denial(args.apk, args.return_method)
