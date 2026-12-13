package dev.parallax.cv10;

import android.app.Activity;

final class OpenXrCheck {
    private OpenXrCheck() {}

    static boolean available() {
        try {
            System.loadLibrary("openxr_loader");
            System.loadLibrary("parallax-openxr-check");
            return true;
        } catch (UnsatisfiedLinkError missing) {
            return false;
        }
    }

    interface Inputs {
        void onSample(int leftActive, float leftTrigger, float leftGrip, float leftX, float leftY,
                      int rightActive, float rightTrigger, float rightGrip, float rightX, float rightY);
    }

    static native String[] collect(Activity activity, int seconds, boolean generic, Inputs inputs);
}
