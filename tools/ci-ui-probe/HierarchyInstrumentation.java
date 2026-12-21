package dev.lsiwo.motionfg.qauiprobe;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Build;
import android.util.Base64;
import android.util.Xml;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import org.xmlpull.v1.XmlSerializer;
import java.util.regex.Pattern;

/** A test-only node snapshot, in its own process, without suppressing accessibility services. */
public final class HierarchyInstrumentation extends Instrumentation {
    private static final int MAX_NODES = 2048;
    private static final int MAX_DEPTH = 80;
    private static final int MAX_BYTES = 224 * 1024;
    private static final Pattern ACTIVE_MOTIONFG_CAST = Pattern.compile(
            "^(?:Screen Cast|Cast), Motion FG(?: 2[.]0 Alpha)?$", Pattern.CASE_INSENSITIVE);
    private int count;
    private boolean clickActiveCast;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        clickActiveCast = args != null && "true".equals(args.getString("clickActiveMotionFgCast"));
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            UiAutomation ui = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            ui.setServiceInfo(info);
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root == null) throw new IOException("No active accessibility window");
            if (clickActiveCast) {
                if (Build.VERSION.SDK_INT != 34 || !"ranchu".equals(Build.HARDWARE)) {
                    root.recycle();
                    throw new IOException("SystemUI action only supported on the API 34 test emulator");
                }
                if (!clickActiveMotionFgCast(root, 0)) {
                    throw new IOException("SystemUI did not accept the active Motion FG Cast tile action");
                }
                result.putString("cast_action", "accepted");
                finish(Activity.RESULT_OK, result);
                return;
            }
            StringWriter out = new StringWriter();
            XmlSerializer serializer = Xml.newSerializer();
            serializer.setOutput(out);
            serializer.startDocument("UTF-8", true);
            serializer.startTag(null, "hierarchy");
            writeNode(serializer, root, 0);
            serializer.endTag(null, "hierarchy");
            serializer.endDocument();
            byte[] snapshot = out.toString().getBytes(StandardCharsets.UTF_8);
            if (snapshot.length > MAX_BYTES) throw new IOException("Hierarchy exceeds byte limit");
            result.putString("snapshot", Base64.encodeToString(snapshot, Base64.NO_WRAP));
            finish(Activity.RESULT_OK, result);
        } catch (IOException | RuntimeException e) {
            result.putString("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private boolean clickActiveMotionFgCast(AccessibilityNodeInfo node, int depth) throws IOException {
        try {
            if (++count > MAX_NODES || depth > MAX_DEPTH) throw new IOException("Hierarchy exceeds node limit");
            if ("com.android.systemui".contentEquals(String.valueOf(node.getPackageName()))
                    && "android.widget.Button".contentEquals(String.valueOf(node.getClassName()))
                    && node.isVisibleToUser() && node.isEnabled() && node.isClickable()
                    && (ACTIVE_MOTIONFG_CAST.matcher(String.valueOf(node.getText())).matches()
                    || ACTIVE_MOTIONFG_CAST.matcher(String.valueOf(node.getContentDescription())).matches())) {
                return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
            for (int i = 0; i < node.getChildCount(); ++i) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null && clickActiveMotionFgCast(child, depth + 1)) return true;
            }
            return false;
        } finally {
            node.recycle();
        }
    }

    private static void attr(XmlSerializer out, String key, CharSequence value) throws IOException {
        if (value == null) return;
        StringBuilder clean = new StringBuilder();
        for (int offset = 0; offset < value.length();) {
            int c = Character.codePointAt(value, offset);
            offset += Character.charCount(c);
            if (c == 9 || c == 10 || c == 13 || (c >= 32 && c <= 0xD7FF)
                    || (c >= 0xE000 && c <= 0xFFFD) || (c >= 0x10000 && c <= 0x10FFFF)) {
                clean.appendCodePoint(c);
            }
        }
        out.attribute(null, key, clean.toString());
    }

    private void writeNode(XmlSerializer out, AccessibilityNodeInfo node, int depth) throws IOException {
        if (++count > MAX_NODES || depth > MAX_DEPTH) throw new IOException("Hierarchy exceeds node limit");
        try {
            out.startTag(null, "node");
            attr(out, "package", node.getPackageName());
            attr(out, "text", node.getText());
            attr(out, "content-desc", node.getContentDescription());
            attr(out, "resource-id", node.getViewIdResourceName());
            attr(out, "class", node.getClassName());
            attr(out, "enabled", Boolean.toString(node.isEnabled()));
            attr(out, "clickable", Boolean.toString(node.isClickable()));
            attr(out, "selected", Boolean.toString(node.isSelected()));
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            attr(out, "bounds", "[" + bounds.left + "," + bounds.top + "]["
                    + bounds.right + "," + bounds.bottom + "]");
            for (int i = 0; i < node.getChildCount(); ++i) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) writeNode(out, child, depth + 1);
            }
            out.endTag(null, "node");
        } finally {
            node.recycle();
        }
    }
}
