"""MediaProjection consent and lifecycle smoke on the dedicated API 34 CI AVD."""
import argparse
import base64
import binascii
import hashlib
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
PROJECTION_DIALOG = re.compile(r'(?:mResumedActivity|topResumedActivity)[^\n]*com\.android\.systemui/[^\n]*MediaProjectionPermissionActivity')
ENTIRE_SCREEN = ('Entire screen', 'Share entire screen')
WHOLE_SCREEN_CHOOSER = ('A single app', 'Single app', 'Share a single app') + ENTIRE_SCREEN
START_CAPTURE = ('Start now', 'Start', 'Share', 'Share screen')
CAST_TILE_ACTIVE = re.compile(r'^(?:Screen Cast|Cast), Motion FG(?: 2\.0 Alpha)?$', re.IGNORECASE)
CAPTURE_SERVICE = re.compile(r'ServiceRecord[^\n]*CaptureService')
OVERLAY_WINDOWS = re.compile(r'^\s*Window #\d+ Window\{[^}]+ u\d+ (Motion FG '
                             r'(?:presentation|controls|FPS counter|quick settings))( EXITING)?\}:?\s*$', re.M)
ACTIVE_OVERLAY_WINDOWS = {'Motion FG presentation', 'Motion FG controls'}
APP_ANR = re.compile(rb'\bam_anr\s*:\s*\[\d+,\s*\d+,\s*' +
                     re.escape(PACKAGE.encode('ascii')) + rb'[,]')
CAPTURE_DISPLAY = re.compile(r'DisplayDeviceInfo\{"Motion FG": uniqueId="virtual:' + re.escape(PACKAGE) + r'(?:[:,"]|$)')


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


def active_cast_tile(root):
    # On API 34 SystemUI the collapsed/expanded tile exposes its current target
    # in its content description. A plain "Screen Cast" label is not sufficient:
    # an inactive tile opens the chooser instead of stopping this projection.
    for node in root.iter('node'):
        if (node.get('package') == SYSUI and node.get('class') == 'android.widget.Button'
                and node.get('enabled') == 'true' and node.get('clickable') == 'true'
                and any(CAST_TILE_ACTIVE.fullmatch(node.get(field, ''))
                        for field in ('text', 'content-desc'))):
            return bounds(node)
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

    def open_overlay_settings(self):
        # Android's Settings can show the accessibility list before it accepts
        # the first navigation input on a cold boot. Retrying the exact row is
        # safe only while the detail switch is absent and the list is visible.
        labels = ('Use Motion FG overlay', 'Use Motion FG')
        deadline = time.monotonic() + 45
        next_tap, taps, snapshots, failed_snapshots = 0.0, 0, 0, 0
        last_packages = []
        while time.monotonic() < deadline:
            try:
                root, _ = self.dump()
            except (subprocess.SubprocessError, ET.ParseError):
                failed_snapshots += 1
                time.sleep(.25)
                continue
            snapshots += 1
            last_packages = sorted({node.get('package') for node in root.iter('node') if node.get('package')})
            if find_click(root, SETTINGS, labels):
                print(f'CAPTURE_QA_OVERLAY_DETAILS_OPEN row_taps={taps} snapshots={snapshots}'
                      f' failed_snapshots={failed_snapshots}', flush=True)
                return
            row = find_click(root, SETTINGS, (ACCESS_LABEL,))
            now = time.monotonic()
            # Use a fresh exact row immediately. On a loaded runner another
            # instrumentation dump can time out, so requiring two identical
            # readings may discard the only valid one without tapping once.
            if row is not None and next_tap <= now < deadline and taps < 3:
                left, top, right, bottom = row
                self.shell('input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
                taps += 1
                next_tap = time.monotonic() + 2.0
            time.sleep(.25)
        raise RuntimeError(f'Motion FG accessibility details did not open after {taps} exact row taps'
                           f' ({snapshots} snapshots, {failed_snapshots} failed, packages={last_packages!r})')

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
            ('lastanr', ('shell', 'dumpsys', 'activity', 'lastanr')),
            ('anr-events', ('logcat', '-b', 'events', '-d', '-s', 'am_anr')),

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

    def capture_state(self, record=None):
        services = self.shell('dumpsys', 'activity', 'services', PACKAGE)
        projection = self.shell('dumpsys', 'media_projection')
        display = self.shell('dumpsys', 'display')
        if not services or not projection or not display:
            raise RuntimeError('Incomplete Android capture diagnostics')
        state = (bool(CAPTURE_SERVICE.search(services)), PACKAGE in projection,
                 bool(CAPTURE_DISPLAY.search(display)))
        if record:
            (self.out / (record + '.txt')).write_text(
                f'service={state[0]} projection={state[1]} virtual_display={state[2]}\n'
                f'--- media_projection ---\n{projection}\n'
                f'--- matching display records ---\n'
                + '\n'.join(line for line in display.splitlines() if CAPTURE_DISPLAY.search(line)),
                encoding='utf-8')
        return state

    def wait_capture_state(self, active, phase):
        last = None
        until = time.monotonic() + 35
        while time.monotonic() < until:
            last = self.capture_state()
            if last == (active, active, active):
                if self.capture_state(phase) == last:
                    return
            time.sleep(.5)
        self.capture_state(phase)
        raise RuntimeError(f'{phase}: expected capture fields all {active}, last={last}')

    def wait_overlay_windows(self, active, phase):
        # The active overlay must really exist before a permission-revocation
        # test counts. A cleared MediaProjection alone is not enough: orphaned
        # presentation/control windows can still obscure Android after Stop.
        path = self.out / f'{phase}-overlay-windows.txt'
        until = time.monotonic() + 20
        found = set()
        while time.monotonic() < until:
            report = self.shell('dumpsys', 'window', 'windows')
            if 'WINDOW MANAGER WINDOWS' not in report or not re.search(r'^\s*Window #\d+ Window\{', report, re.M):
                time.sleep(.5)
                continue
            entries = OVERLAY_WINDOWS.findall(report)
            found = {name + exiting for name, exiting in entries}
            path.write_text('\n'.join(sorted(found)) + '\n', encoding='ascii')
            matches = ACTIVE_OVERLAY_WINDOWS.issubset(found) if active else not found
            if matches:
                print(f'CAPTURE_QA_OVERLAY_WINDOWS phase={phase} active={active}', flush=True)
                return
            time.sleep(.5)
        raise RuntimeError(f'{phase}: expected overlay active={active}, found={sorted(found)!r}')

    def assert_idle(self):
        services = self.shell('dumpsys', 'activity', 'services', PACKAGE)
        if CAPTURE_SERVICE.search(services):
            raise RuntimeError('CaptureService exists after denying consent')
        if PACKAGE in self.shell('dumpsys', 'media_projection'):
            raise RuntimeError('Projection exists after denying consent')

    def install_consent_fixture(self, apk):
        self.adb('install', '-t', str(apk), timeout=120)
        # On the disposable API 34 AVD isolate the capture test from the
        # unrelated notification prompt. Never grant MediaProjection consent.
        self.shell('pm', 'grant', PACKAGE, NOTIFICATION_PERMISSION)

    def prepare_capture(self, apk, return_method):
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
        (self.out / 'apk-sha256.txt').write_text(
            hashlib.sha256(apk.read_bytes()).hexdigest() + '\n', encoding='ascii')
        self.install_consent_fixture(apk)
        self.shell('wm', 'user-rotation', 'lock', '0')
        self.shell('settings', 'put', 'system', 'font_scale', '1.0')
        self.adb('logcat', '-c')
        self.start_launcher()
        self.tap(LAUNCH)
        self.open_overlay_settings()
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

    def test_denial(self, apk, return_method):
        self.prepare_capture(apk, return_method)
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


    def wait_projection_dialog(self):
        until = time.monotonic() + 25
        while time.monotonic() < until:
            activities = self.shell('dumpsys', 'activity', 'activities')
            if PROJECTION_DIALOG.search(activities):
                return
            time.sleep(.4)
        raise RuntimeError('Android MediaProjection permission activity is not in the foreground')

    def allow_test_projection(self):
        # Called only by the dedicated consent lifecycle on a wiped CI emulator.
        # When Android offers partial/full sharing, explicitly select the screen
        # of that emulator (no connected device, signed-in account, or user data).
        self.wait_projection_dialog()
        root, raw = self.dump()
        (self.out / 'permission-before-approval.xml').write_bytes(raw)
        if not any(n.get('package') == SYSUI and 'motion fg' in
                   ' '.join((n.get('text', ''), n.get('content-desc', ''))).casefold()
                   for n in root.iter('node')):
            raise RuntimeError('Consent dialog does not identify Motion FG')
        if find_click(root, SYSUI, WHOLE_SCREEN_CHOOSER,
                      ('com.android.systemui:id/screen_share_mode_spinner',)):
            self.click_system(SYSUI, WHOLE_SCREEN_CHOOSER,
                              ('com.android.systemui:id/screen_share_mode_spinner',))
            self.click_system(SYSUI, ENTIRE_SCREEN)
        self.wait_projection_dialog()
        # Match the visible affirmative label, not generic button coordinates
        # or an Android notification permission dialog.
        self.click_system(SYSUI, START_CAPTURE)

    def stop_from_system_ui(self):
        # The AOSP Screen Cast tile disconnects the active MediaProjection
        # instead of showing a device chooser when no other route is active.
        # Only configure tiles on the dedicated wiped AVD, never on a real device.
        self.shell('settings', 'put', 'secure', 'sysui_qs_tiles', 'cast,internet,screenrecord')
        self.shell('cmd', 'statusbar', 'expand-settings')
        self.wait_capture_state(True, 'projection-before-system-stop')
        previous = None
        until = time.monotonic() + 25
        while time.monotonic() < until:
            try:
                root, raw = self.dump()
            except (subprocess.SubprocessError, ET.ParseError):
                previous = None
                time.sleep(.4)
                continue
            box = active_cast_tile(root)
            if box is not None and box == previous:
                if self.capture_state() != (True, True, True):
                    raise RuntimeError('Projection ended before the SystemUI action')
                (self.out / 'cast-tile-before-action.xml').write_bytes(raw)
                # Invoke the exact visible SystemUI control via Android's
                # accessibility action, not coordinates that another window
                # (e.g. the active overlay) could consume.
                action = self.adb('shell', 'am', 'instrument', '-w', '-r',
                                  '-e', 'clickActiveMotionFgCast', 'true', PROBE, timeout=18)
                (self.out / 'cast-tile-action.txt').write_bytes(action)
                if not (re.search(rb'(?m)^INSTRUMENTATION_RESULT: cast_action=accepted\r?$', action)
                        and re.search(rb'(?m)^INSTRUMENTATION_CODE: -1\r?$', action)):
                    raise RuntimeError('SystemUI Cast tile accessibility action was not accepted')
                break
            previous = box
            time.sleep(.4)
        else:
            raise RuntimeError('Active Motion FG Cast tile did not become clickable and stable')
        self.wait_capture_state(False, 'projection-after-system-stop')
        logs = self.adb('logcat', '-d', '-s', 'MotionFG:I').decode('utf-8', 'replace')
        (self.out / 'app-after-system-stop.txt').write_text(logs[-65536:], encoding='utf-8')
        if not re.search(r'Capture session (?:CAPTURING|SUSPENDED|RESIZING) -> STOPPING \(stop requested\)', logs):
            raise RuntimeError('Active app session did not receive a projection stop request')
        self.shell('cmd', 'statusbar', 'collapse')
        print('CAPTURE_QA_SYSTEMUI_CAST_STOP_CLEANUP', flush=True)

    def test_lifecycle(self, apk, return_method, stop_by_system=False):
        self.prepare_capture(apk, return_method)
        self.tap(SELECT_LABEL)
        self.allow_test_projection()
        self.wait_capture_state(True, 'projection-active')
        self.wait_overlay_windows(True, 'capture-active')
        print('CAPTURE_QA_ACTIVE_FRAMEWORK_PROJECTION_AND_VIRTUAL_DISPLAY', flush=True)
        if stop_by_system:
            self.stop_from_system_ui()
            self.start_launcher()
        else:
            self.start_launcher()
            self.tap('Stop processing')
            self.wait_capture_state(False, 'projection-stopped')
        self.wait_overlay_windows(False, 'capture-stopped')
        self.wait((), (SELECT_LABEL,))
        self.tap(SELECT_LABEL)
        self.wait_projection_dialog()
        self.click_system(SYSUI, ('Cancel', 'Don’t allow', "Don't allow"),
                          ('android:id/button2',))
        self.wait((), (SELECT_LABEL,))
        self.wait_capture_state(False, 'fresh-consent-denied')
        anrs = self.adb('logcat', '-b', 'events', '-d', '-s', 'am_anr')
        (self.out / 'capture-lifecycle-anr-events.txt').write_bytes(anrs[-65536:])
        if APP_ANR.search(anrs):
            raise RuntimeError('Android recorded a Motion FG ANR in the capture lifecycle')
        marker = ('ALPHA_API34_CAPTURE_SYSTEM_STOP_AND_FRESH_CONSENT_PASS' if stop_by_system
                  else 'ALPHA_API34_CAPTURE_START_STOP_AND_FRESH_CONSENT_PASS')
        print(marker, flush=True)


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
    active_dump = """WINDOW MANAGER WINDOWS (dumpsys window windows)
  Window #3 Window{3e81 u0 Motion FG controls}:
  Window #4 Window{bfd8 u0 Motion FG presentation}:
  Window #5 Window{5cd4 u0 other/Motion FG quick settings}:
  Window #6 Window{5cd4 u0 Motion FG quick settings preview}:
    mFocusedWindow=Window{abab u0 Motion FG FPS counter}
"""
    assert set(OVERLAY_WINDOWS.findall(active_dump)) == {(name, "") for name in ACTIVE_OVERLAY_WINDOWS}
    assert OVERLAY_WINDOWS.findall("  Window #3 Window{3e81 u0 Motion FG controls EXITING}:") == [
        ("Motion FG controls", " EXITING"),
    ]
    assert not OVERLAY_WINDOWS.findall("  Window #1 Window{f00d u0 Motion FG unrelated}:")
    assert APP_ANR.search(b'I am_anr : [0,3124,dev.lsiwo.motionfg.alpha,0,Input dispatch timed out]')
    assert not APP_ANR.search(b'I am_anr : [0,3124,dev.lsiwo.motionfg.alphax,0,Input dispatch timed out]')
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

    from unittest.mock import patch

    class FakeSettings(ConsentProbe):
        def __init__(self, detail_after, unrelated=False):
            self.detail_after = detail_after
            self.unrelated = unrelated
            self.elapsed = 0.0
            self.commands = []

        def dump(self):
            text = 'Use Motion FG overlay' if len(self.commands) >= self.detail_after else ACCESS_LABEL
            package = PERMISSION if self.unrelated else SETTINGS
            return ET.fromstring(f'<hierarchy><node package="{package}" text="{text}" '
                                 'enabled="true" clickable="true" bounds="[2,4][6,8]" /></hierarchy>'), None

        def shell(self, *args):
            self.commands.append(args)

        def sleep(self, seconds):
            self.elapsed += seconds

        def run(self):
            with patch.object(time, 'monotonic', lambda: self.elapsed), patch.object(time, 'sleep', self.sleep):
                return self.open_overlay_settings()

    for expected in (0, 1, 2, 3):
        settings = FakeSettings(expected)
        settings.run()
        assert settings.commands == [('input', 'tap', '4', '6')] * expected
    class IntermittentSettings(FakeSettings):
        def __init__(self):
            super().__init__(1)
            self.snapshots = 0

        def dump(self):
            self.snapshots += 1
            if self.snapshots % 2:
                self.elapsed += 14.0
                raise ET.ParseError('intermittent instrumentation timeout')
            return super().dump()

    jitter = IntermittentSettings()
    jitter.run()
    assert jitter.commands == [('input', 'tap', '4', '6')] and jitter.snapshots == 4
    for unexpected, expected_taps in ((FakeSettings(4), 3), (FakeSettings(1, unrelated=True), 0)):
        try:
            unexpected.run()
        except RuntimeError:
            assert len(unexpected.commands) == expected_taps
        else:
            raise AssertionError('Never accept missing details or tap a foreign permission prompt')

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
    assert PROJECTION_DIALOG.search(
        '  mResumedActivity: ActivityRecord{42 u0 com.android.systemui/.mediaprojection.permission.MediaProjectionPermissionActivity t5}')
    assert not PROJECTION_DIALOG.search(
        '  mResumedActivity: ActivityRecord{42 u0 com.google.android.permissioncontroller/.GrantPermissionsActivity t5}')
    assert CAPTURE_DISPLAY.search('  DisplayDeviceInfo{"Motion FG": uniqueId="virtual:dev.lsiwo.motionfg.alpha"}')
    assert not CAPTURE_DISPLAY.search('  displayName=Motion FG')
    assert not CAPTURE_DISPLAY.search('  DisplayDeviceInfo{"Motion FG fixture": uniqueId="local:0"}')
    def cast_node(package, label):
        return ET.fromstring(f'<hierarchy><node package="{package}" content-desc="{label}" '
                             'class="android.widget.Button" enabled="true" clickable="true" '
                             'bounds="[1,2][3,4]" /></hierarchy>')
    assert active_cast_tile(cast_node(SYSUI, 'Screen Cast, Motion FG 2.0 Alpha')) == (1, 2, 3, 4)
    assert active_cast_tile(cast_node(PACKAGE, 'Screen Cast, Motion FG 2.0 Alpha')) is None
    cast_exact = cast_node(SYSUI, 'Screen Cast')
    next(cast_exact.iter('node')).set('text', 'Screen Cast, Motion FG 2.0 Alpha')
    assert active_cast_tile(cast_exact) == (1, 2, 3, 4)
    assert active_cast_tile(cast_node(SYSUI, 'Screen Cast')) is None
    assert active_cast_tile(cast_node(SYSUI, 'Screen Cast, Unrelated TV')) is None
    print('CAPTURE_CONSENT_TEST_HELPERS_PASS')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--self-test', action='store_true')
    mode.add_argument('--ci-emulator', action='store_true')
    parser.add_argument('--out', type=Path)
    parser.add_argument('--scenario', choices=('denial', 'lifecycle', 'system-revoke'), default='denial')
    parser.add_argument('--apk', type=Path)
    parser.add_argument('--return-method', choices=('back', 'relaunch'), default='relaunch')
    args = parser.parse_args()
    if args.self_test:
        self_test()
    elif args.out is None or args.apk is None or not args.apk.is_file():
        parser.error('--ci-emulator requires --out and --apk')
    else:
        args.out.mkdir(parents=True, exist_ok=False)
        probe = ConsentProbe(args.out)
        if args.scenario in ('lifecycle', 'system-revoke'):
            try:
                probe.test_lifecycle(args.apk, args.return_method,
                                     stop_by_system=args.scenario == 'system-revoke')
            except (RuntimeError, subprocess.SubprocessError, ET.ParseError):
                probe.snapshot_overlay('lifecycle-failure')
                raise
        else:
            try:
                probe.test_denial(args.apk, args.return_method)
            except (RuntimeError, subprocess.SubprocessError, ET.ParseError):
                probe.snapshot_overlay('denial-failure')
                raise
