package com.ivan.rokidslice;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

public class MainActivity extends Activity {

    private static final int REQUEST_CAMERA = 1;

    private BladeView view;
    private HandSource source;
    private boolean asked;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // The glasses' display sleeps within seconds unless told otherwise.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new BladeView(this);
        setContentView(view);
        view.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        view.tapAction = this::askForCamera;
    }

    private boolean hasCamera() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void askForCamera() {
        view.setSource(null, "ASKING FOR THE CAMERA.\nIF A SYSTEM PROMPT APPEARS:\nSWIPE TO \"ALLOW\", THEN TAP.");
        requestPermissions(new String[] {Manifest.permission.CAMERA}, REQUEST_CAMERA);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQUEST_CAMERA) return;
        if (hasCamera()) {
            if (resumed) startTracking();
        } else {
            view.setSource(null, "NO CAMERA PERMISSION.\nTAP TO ASK AGAIN.");
        }
    }

    private void startTracking() {
        if (source == null) source = new HandSource(this, view::onHand);
        source.start();
        view.setSource(source, null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        view.onResume();
        if (hasCamera()) {
            startTracking();
        } else if (!asked) {
            asked = true;
            askForCamera();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        view.onPause();
        // The camera and the model are released whenever the app is not in front.
        if (source != null) source.stop();
        super.onPause();
    }

    // Handled at Activity level so input works whichever view has focus.
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (view.onKey(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (view.onScroll(event)) {
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }
}
