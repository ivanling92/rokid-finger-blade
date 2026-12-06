package com.ivan.rokidslice;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.tasks.components.containers.Landmark;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.core.Delegate;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;

/**
 * Camera frames in, hand landmarks out.
 *
 * The camera delivers 640x480 YUV frames to a background thread. Each one is
 * converted to an upright RGB bitmap (the sensor is mounted sideways in the
 * glasses) and handed to MediaPipe's Hand Landmarker, which runs on the GPU if
 * it can and the CPU otherwise. Only one frame is in flight at a time; frames
 * that arrive meanwhile are dropped, so the result is always fresh.
 */
final class HandSource {

    interface Listener {
        /** Called on a background thread. {@code hand} is null when no hand is in view. */
        void onHand(HandFrame hand);
    }

    private static final String TAG = "FingerBlade";
    private static final String MODEL = "hand_landmarker.task";
    private static final int WANT_WIDTH = 640, WANT_HEIGHT = 480;

    private final Context context;
    private final Listener listener;

    private HandlerThread thread;
    private Handler handler;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private volatile HandLandmarker landmarker;
    private volatile boolean running;

    private int rotation; // degrees clockwise to turn a sensor frame upright
    private int[] pixels;
    private Bitmap bitmap;
    private byte[] yBytes, uBytes, vBytes;
    private volatile boolean inFlight;
    private long inFlightSince, lastTimestamp;
    private float pendingAspect = 0.75f;

    // Shown on screen so problems can be read off the glasses.
    volatile String status = "STARTING";
    volatile String delegate = "-";
    volatile String frameInfo = "-";
    volatile float fps;
    volatile float latencyMs;
    private int resultsInWindow;
    private long windowStart;

    HandSource(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    void start() {
        if (running) return;
        running = true;
        thread = new HandlerThread("hand-source");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> {
            status = "LOADING HAND MODEL";
            landmarker = create(Delegate.GPU);
            if (landmarker == null) landmarker = create(Delegate.CPU);
            if (landmarker == null) {
                status = "HAND MODEL FAILED TO LOAD";
                return;
            }
            openCamera();
        });
    }

    void stop() {
        if (!running) return;
        running = false;
        final HandlerThread old = thread;
        handler.post(() -> {
            closeCamera();
            HandLandmarker l = landmarker;
            landmarker = null;
            if (l != null) {
                try {
                    l.close();
                } catch (RuntimeException e) {
                    Log.w(TAG, "closing the landmarker: " + e.getMessage());
                }
            }
            old.quitSafely();
        });
        // Wait for the camera and model to be released, so a quick restart cannot trip over them.
        try {
            old.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        inFlight = false;
        status = "STOPPED";
    }

    // ------------------------------------------------------------- MediaPipe

    private HandLandmarker create(Delegate which) {
        try {
            HandLandmarker.HandLandmarkerOptions options = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).setDelegate(which).build())
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setResultListener((result, input) -> deliver(result))
                    .setErrorListener(error -> onError(which, error))
                    .build();
            HandLandmarker created = HandLandmarker.createFromOptions(context, options);
            delegate = which.name();
            Log.i(TAG, "hand landmarker ready on " + which);
            return created;
        } catch (Throwable e) {
            Log.w(TAG, "hand landmarker failed to start on " + which + ": " + e);
            return null;
        }
    }

    private void onError(Delegate which, RuntimeException error) {
        Log.w(TAG, "hand landmarker error on " + which + ": " + error.getMessage());
        inFlight = false;
        // The GPU path can fail only once frames arrive; fall back to the CPU.
        if (which == Delegate.GPU && running) {
            handler.post(() -> {
                HandLandmarker old = landmarker;
                landmarker = null;
                if (old != null) {
                    try {
                        old.close();
                    } catch (RuntimeException ignored) {
                    }
                }
                landmarker = create(Delegate.CPU);
                if (landmarker == null) status = "HAND MODEL FAILED: " + error.getMessage();
            });
        }
    }

    private void deliver(HandLandmarkerResult result) {
        long now = SystemClock.uptimeMillis();
        inFlight = false;
        latencyMs += 0.2f * ((now - result.timestampMs()) - latencyMs);
        resultsInWindow++;
        if (windowStart == 0) windowStart = now;
        if (now - windowStart >= 1000) {
            fps = resultsInWindow * 1000f / (now - windowStart);
            resultsInWindow = 0;
            windowStart = now;
        }

        HandFrame frame = null;
        List<List<NormalizedLandmark>> hands = result.landmarks();
        List<List<Landmark>> worlds = result.worldLandmarks();
        if (!hands.isEmpty() && !worlds.isEmpty()
                && hands.get(0).size() >= HandFrame.POINTS && worlds.get(0).size() >= HandFrame.POINTS) {
            frame = new HandFrame();
            frame.aspect = pendingAspect;
            for (int i = 0; i < HandFrame.POINTS; i++) {
                NormalizedLandmark p = hands.get(0).get(i);
                frame.image[i * 3] = p.x();
                frame.image[i * 3 + 1] = p.y();
                frame.image[i * 3 + 2] = p.z();
                Landmark q = worlds.get(0).get(i);
                frame.world[i * 3] = q.x();
                frame.world[i * 3 + 1] = q.y();
                frame.world[i * 3 + 2] = q.z();
            }
        }
        listener.onHand(frame);
    }

    // ---------------------------------------------------------------- camera

    @SuppressLint("MissingPermission") // MainActivity only starts us once the permission is held
    private void openCamera() {
        CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        try {
            String chosen = null;
            for (String id : manager.getCameraIdList()) {
                Integer facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (chosen == null) chosen = id;
                // "Back" is the world-facing camera, which on glasses is the only useful one.
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    chosen = id;
                    break;
                }
            }
            if (chosen == null) {
                status = "NO CAMERA FOUND";
                return;
            }
            CameraCharacteristics info = manager.getCameraCharacteristics(chosen);
            Integer orientation = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
            rotation = orientation == null ? 0 : ((orientation % 360) + 360) % 360;
            Size size = pickSize(info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP));
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::onImage, handler);
            Log.i(TAG, "camera " + chosen + " " + size + " rotation " + rotation);
            status = "OPENING CAMERA";
            manager.openCamera(chosen, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice device) {
                    camera = device;
                    if (!running) {
                        closeCamera();
                        return;
                    }
                    startSession();
                }

                @Override
                public void onDisconnected(CameraDevice device) {
                    status = "CAMERA IN USE ELSEWHERE";
                    device.close();
                    camera = null;
                }

                @Override
                public void onError(CameraDevice device, int error) {
                    status = "CAMERA ERROR " + error;
                    device.close();
                    camera = null;
                }
            }, handler);
        } catch (CameraAccessException | RuntimeException e) {
            Log.e(TAG, "camera failed to open", e);
            status = "CAMERA FAILED: " + e.getClass().getSimpleName();
        }
    }

    /** The supported size nearest 640x480: enough for hands, cheap to convert. */
    private static Size pickSize(StreamConfigurationMap map) {
        Size best = new Size(WANT_WIDTH, WANT_HEIGHT);
        Size[] sizes = map == null ? null : map.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) return best;
        long bestScore = Long.MAX_VALUE;
        for (Size s : sizes) {
            long score = Math.abs((long) s.getWidth() * s.getHeight() - (long) WANT_WIDTH * WANT_HEIGHT)
                    + (s.getWidth() * 3 == s.getHeight() * 4 ? 0 : 40_000); // prefer 4:3
            if (score < bestScore) {
                bestScore = score;
                best = s;
            }
        }
        return best;
    }

    private void startSession() {
        try {
            final CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(reader.getSurface());
            camera.createCaptureSession(Collections.singletonList(reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession configured) {
                            session = configured;
                            try {
                                configured.setRepeatingRequest(request.build(), null, handler);
                                status = "RUNNING";
                            } catch (CameraAccessException | RuntimeException e) {
                                status = "CAMERA STREAM FAILED";
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession failed) {
                            status = "CAMERA SETUP FAILED";
                        }
                    }, handler);
        } catch (CameraAccessException | RuntimeException e) {
            Log.e(TAG, "camera session failed", e);
            status = "CAMERA SESSION FAILED";
        }
    }

    private void closeCamera() {
        try {
            if (session != null) session.close();
        } catch (RuntimeException ignored) {
        }
        session = null;
        if (camera != null) camera.close();
        camera = null;
        if (reader != null) reader.close();
        reader = null;
    }

    private void onImage(ImageReader source) {
        Image image = null;
        try {
            image = source.acquireLatestImage();
            if (image == null) return;
            HandLandmarker active = landmarker;
            long now = SystemClock.uptimeMillis();
            // A result that never came back must not stall the stream for good.
            if (inFlight && now - inFlightSince > 1500) inFlight = false;
            if (active == null || inFlight || !running) return;

            toUprightBitmap(image);
            pendingAspect = bitmap.getWidth() / (float) bitmap.getHeight();
            frameInfo = bitmap.getWidth() + "x" + bitmap.getHeight();
            long timestamp = Math.max(now, lastTimestamp + 1); // must strictly increase
            lastTimestamp = timestamp;
            inFlight = true;
            inFlightSince = now;
            active.detectAsync(new BitmapImageBuilder(bitmap).build(), timestamp);
        } catch (Throwable e) {
            inFlight = false;
            Log.w(TAG, "frame dropped: " + e);
        } finally {
            if (image != null) image.close();
        }
    }

    /** YUV_420_888 to ARGB, turned upright in the same pass. */
    private void toUprightBitmap(Image image) {
        int w = image.getWidth(), h = image.getHeight();
        Image.Plane[] planes = image.getPlanes();
        yBytes = read(planes[0].getBuffer(), yBytes);
        uBytes = read(planes[1].getBuffer(), uBytes);
        vBytes = read(planes[2].getBuffer(), vBytes);
        int yRow = planes[0].getRowStride(), yPix = planes[0].getPixelStride();
        int cRow = planes[1].getRowStride(), cPix = planes[1].getPixelStride();

        boolean sideways = rotation == 90 || rotation == 270;
        int outW = sideways ? h : w, outH = sideways ? w : h;
        if (pixels == null || pixels.length != w * h) pixels = new int[w * h];
        if (bitmap == null || bitmap.getWidth() != outW || bitmap.getHeight() != outH) {
            bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        }

        final int yLimit = yBytes.length, cLimit = Math.min(uBytes.length, vBytes.length);
        for (int row = 0; row < h; row++) {
            int yBase = row * yRow, cBase = (row >> 1) * cRow;
            for (int col = 0; col < w; col++) {
                int yIndex = yBase + col * yPix, cIndex = cBase + (col >> 1) * cPix;
                int y = yIndex < yLimit ? (yBytes[yIndex] & 0xff) : 0;
                int u = 128, v = 128;
                if (cIndex < cLimit) {
                    u = uBytes[cIndex] & 0xff;
                    v = vBytes[cIndex] & 0xff;
                }
                int c = y - 16, d = u - 128, e = v - 128;
                int r = (298 * c + 409 * e + 128) >> 8;
                int g = (298 * c - 100 * d - 208 * e + 128) >> 8;
                int b = (298 * c + 516 * d + 128) >> 8;
                r = r < 0 ? 0 : Math.min(r, 255);
                g = g < 0 ? 0 : Math.min(g, 255);
                b = b < 0 ? 0 : Math.min(b, 255);

                int outX, outY;
                switch (rotation) {
                    case 90:
                        outX = h - 1 - row;
                        outY = col;
                        break;
                    case 180:
                        outX = w - 1 - col;
                        outY = h - 1 - row;
                        break;
                    case 270:
                        outX = row;
                        outY = w - 1 - col;
                        break;
                    default:
                        outX = col;
                        outY = row;
                        break;
                }
                pixels[outY * outW + outX] = 0xff000000 | (r << 16) | (g << 8) | b;
            }
        }
        bitmap.setPixels(pixels, 0, outW, 0, 0, outW, outH);
    }

    private static byte[] read(ByteBuffer buffer, byte[] reuse) {
        int size = buffer.remaining();
        byte[] out = reuse != null && reuse.length == size ? reuse : new byte[size];
        buffer.get(out);
        return out;
    }
}
