package com.shahaabapps.obscura.probe;

import android.accessibilityservice.AccessibilityService;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Test APK only. The counterpart of A11yProbeService: a service that declares itself an
 * accessibility tool (isAccessibilityTool="true"), standing in for TalkBack or Switch Access. It
 * logs what it can read in Obscura's window under the tag "A11yToolProbe", so a test can check
 * that the PIN pad and secret fields stay usable by assistive tools while a parental control app
 * is running beside them.
 *
 * Whether the platform honours the tool flag for a service that is not preinstalled is itself
 * something to check: if this probe sees no more than A11yProbe on a screen the app marks
 * sensitive, the flag was not honoured and the result says nothing about TalkBack.
 */
public class A11yToolProbeService extends AccessibilityService {

    private static final String TAG = "A11yToolProbe";
    private static final String OBSCURA = "com.shahaabapps.Obscura";

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getPackageName() == null || !OBSCURA.contentEquals(event.getPackageName())) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || root.getPackageName() == null || !OBSCURA.contentEquals(root.getPackageName())) return;
        StringBuilder seen = new StringBuilder();
        collect(root, seen, 0);
        Log.i(TAG, "screen " + seen);
    }

    private void collect(AccessibilityNodeInfo node, StringBuilder out, int depth) {
        if (node == null || depth > 60) return;
        if (node.getText() != null) out.append('[').append(node.getText()).append(']');
        if (node.getContentDescription() != null) out.append('[').append(node.getContentDescription()).append(']');
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), out, depth + 1);
    }

    @Override
    public void onInterrupt() {
    }
}
