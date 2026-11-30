package com.shahaabapps.obscura.probe;

import android.accessibilityservice.AccessibilityService;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * Test APK only. An ordinary accessibility service, the way a parental control app is one: not
 * an assistive tool, so Obscura's sensitive screens are closed to it. It logs, under the tag
 * "A11yProbe", every event it gets from Obscura and every text it can read in Obscura's window,
 * each wrapped in brackets, so a test can tell what such an app is able to see.
 */
public class A11yProbeService extends AccessibilityService {

    private static final String TAG = "A11yProbe";
    private static final String OBSCURA = "com.shahaabapps.Obscura";

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getPackageName() == null || !OBSCURA.contentEquals(event.getPackageName())) return;
        StringBuilder texts = new StringBuilder();
        for (CharSequence text : event.getText()) texts.append('[').append(text).append(']');
        if (event.getContentDescription() != null) texts.append('[').append(event.getContentDescription()).append(']');
        Log.i(TAG, "event " + AccessibilityEvent.eventTypeToString(event.getEventType()) + " " + texts);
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
