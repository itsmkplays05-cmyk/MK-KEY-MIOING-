package com.itskeyn.keymapper.service;

import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Placeholder. Gesture / key engine arrives in deliverable 5. */
public class KeyAccessibilityService extends AccessibilityService {
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override protected boolean onKeyEvent(KeyEvent e) { return false; }
}
