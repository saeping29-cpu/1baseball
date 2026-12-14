package com.example.automotion;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public class MotionService extends AccessibilityService {
    public static MotionService instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private View overlay;
    private WindowManager.LayoutParams overlayParams;
    private View recordPanel;
    private boolean recording;
    private boolean previewing;
    private final List<Stroke> strokes = new ArrayList<>();
    private long recordingStart;
    private boolean playing;
    private int runToken;
    private long lastScreenshotRequest;
    private static final String KEY = "recording";
    private static final String RETRY_UNCHANGED_TAP = "retry_unchanged_tap";
    private static final int MAX_STROKES = 200;

    static class Point {
        float x, y;
        long ms;
        Point(float x, float y, long ms) { this.x = x; this.y = y; this.ms = ms; }
    }
    static class Stroke {
        long start, duration;
        List<Point> points = new ArrayList<>();
    }

    @Override protected void onServiceConnected() {
        instance = this;
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
        read();
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { stop(); }
    @Override public void onDestroy() { stop(); instance = null; super.onDestroy(); }

    public static int savedCount(Context context) {
        try { return new JSONArray(context.getSharedPreferences("motion", MODE_PRIVATE).getString(KEY, "[]")).length(); }
        catch (JSONException e) { return 0; }
    }
    public boolean hasRecording() { return !strokes.isEmpty(); }

    public static boolean retryUnchangedTap(Context context) {
        return context.getSharedPreferences("motion", MODE_PRIVATE).getBoolean(RETRY_UNCHANGED_TAP, true);
    }

    public static void setRetryUnchangedTap(Context context, boolean enabled) {
        context.getSharedPreferences("motion", MODE_PRIVATE).edit().putBoolean(RETRY_UNCHANGED_TAP, enabled).apply();
    }

    public void recordAfterDelay() {
        stop();
        int token = ++runToken;
        toast("4초 안에 대상 앱을 여세요.");
        handler.postDelayed(() -> { if (token == runToken) startRecording(); }, 4000);
    }

    public void startRecording() {
        stop();
        strokes.clear();
        recording = true;
        recordingStart = SystemClock.uptimeMillis();
        FrameLayout panel = new FrameLayout(this);
        recordPanel = panel;
        DrawView pad = new DrawView(this);
        panel.addView(pad, new FrameLayout.LayoutParams(-1, -1));
        Button done = new Button(this);
        done.setText("녹화 완료");
        done.setOnClickListener(v -> {
            recording = false;
            recordPanel = null;
            removeOverlay();
            write();
            toast("동작 " + strokes.size() + "개 저장됨. 앱으로 돌아가 재생하세요.");
        });
        FrameLayout.LayoutParams controls = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        controls.setMargins(0, 16, 16, 0);
        panel.addView(done, controls);
        show(panel, -1, -1, Gravity.TOP | Gravity.START);
        toast("손을 뗄 때마다 아래 앱에도 동작이 실행됩니다.");
    }

    public void play(int times) {
        if (strokes.isEmpty()) return;
        stop();
        playing = true;
        int token = ++runToken;
        Button stop = new Button(this);
        stop.setText("■ 중지");
        stop.setOnClickListener(v -> stop());
        show(stop, -2, -2, Gravity.TOP | Gravity.START);
        handler.postDelayed(() -> dispatch(0, 0, times, token), 2000);
    }

    private void dispatch(int index, int round, int times, int token) {
        if (!playing || token != runToken) return;
        if (index == strokes.size()) {
            if (round + 1 == times) { stop(); toast("재생 완료"); return; }
            handler.postDelayed(() -> dispatch(0, round + 1, times, token), 500);
            return;
        }
        Stroke s = strokes.get(index);
        GestureDescription gesture = toGesture(s);
        long gap = index == 0 ? (round == 0 ? s.start : 0) : Math.max(0, s.start - strokes.get(index - 1).start - strokes.get(index - 1).duration);
        handler.postDelayed(() -> {
            if (!playing || token != runToken) return;
            boolean checkTap = isTap(s) && retryUnchangedTap(this);
            if (checkTap && android.os.Build.VERSION.SDK_INT >= 30) {
                captureScreen(before -> {
                    if (!playing || token != runToken) { if (before != null) before.recycle(); return; }
                    sendGesture(gesture, () -> {
                        if (before == null) { dispatch(index + 1, round, times, token); return; }
                        handler.postDelayed(() -> captureScreen(after -> {
                            if (!playing || token != runToken) { before.recycle(); if (after != null) after.recycle(); return; }
                            if (after == null) { before.recycle(); dispatch(index + 1, round, times, token); return; }
                            Point touch = s.points.get(0);
                            boolean changed = changedPixels(before, after, (int) touch.x, (int) touch.y) >= 0.03;
                            if (before != null) before.recycle();
                            if (after != null) after.recycle();
                            if (changed) {
                                dispatch(index + 1, round, times, token);
                            } else {
                                toast("화면 변화가 없어 탭을 한 번 더 시도합니다.");
                                sendGesture(gesture, () -> dispatch(index + 1, round, times, token), token);
                            }
                        }), 500);
                    }, token);
                });
            } else {
                sendGesture(gesture, () -> dispatch(index + 1, round, times, token), token);
            }
        }, Math.min(gap, 30000));
    }

    private boolean isTap(Stroke stroke) {
        if (stroke.points.size() < 2) return true;
        Point first = stroke.points.get(0);
        for (Point point : stroke.points) if (Math.hypot(point.x - first.x, point.y - first.y) > 18) return false;
        return stroke.duration < 500;
    }

    private interface BitmapCallback { void done(Bitmap bitmap); }
    private void captureScreen(BitmapCallback callback) {
        if (android.os.Build.VERSION.SDK_INT < 30) { callback.done(null); return; }
        long wait = Math.max(0, 500 - (SystemClock.uptimeMillis() - lastScreenshotRequest));
        handler.postDelayed(() -> captureScreenNow(callback), wait);
    }

    private void captureScreenNow(BitmapCallback callback) {
        lastScreenshotRequest = SystemClock.uptimeMillis();
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, command -> handler.post(command), new TakeScreenshotCallback() {
                @Override public void onSuccess(ScreenshotResult result) {
                    Bitmap bitmap = null;
                    HardwareBuffer buffer = result.getHardwareBuffer();
                    try {
                        Bitmap hardware = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                        if (hardware != null) bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false);
                    } catch (RuntimeException ignored) { }
                    finally { if (buffer != null) buffer.close(); }
                    callback.done(bitmap);
                }
                @Override public void onFailure(int errorCode) { callback.done(null); }
            });
        } catch (RuntimeException e) { callback.done(null); }
    }

    private double changedPixels(Bitmap before, Bitmap after, int centerX, int centerY) {
        if (before.getWidth() != after.getWidth() || before.getHeight() != after.getHeight()) return 1.0;
        int width = before.getWidth(), height = before.getHeight();
        int regionWidth = Math.max(160, width / 5), regionHeight = Math.max(120, height / 5);
        int left = Math.max(0, Math.min(width - 1, centerX - regionWidth / 2));
        int top = Math.max(0, Math.min(height - 1, centerY - regionHeight / 2));
        int right = Math.min(width, left + regionWidth), bottom = Math.min(height, top + regionHeight);
        int changed = 0, sampled = 0;
        for (int y = top; y < bottom; y += 4) {
            for (int x = left; x < right; x += 4) {
                int a = before.getPixel(x, y), b = after.getPixel(x, y);
                int delta = Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b)) + Math.abs(Color.blue(a) - Color.blue(b));
                if (delta >= 72) changed++;
                sampled++;
            }
        }
        return sampled == 0 ? 0 : (double) changed / sampled;
    }

    private void sendGesture(GestureDescription gesture, Runnable onCompleted, int token) {
        boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { if (playing && token == runToken) onCompleted.run(); }
            @Override public void onCancelled(GestureDescription g) { if (token == runToken) { stop(); toast("동작이 취소되어 재생을 멈췄습니다."); } }
        }, handler);
        if (!accepted) { stop(); toast("터치를 실행할 수 없습니다."); }
    }

    private GestureDescription toGesture(Stroke s) {
        Path path = new Path();
        Point first = s.points.get(0);
        path.moveTo(first.x, first.y);
        for (int i = 1; i < s.points.size(); i++) {
            Point p = s.points.get(i);
            path.lineTo(p.x, p.y);
        }
        long max = GestureDescription.getMaxGestureDuration();
        long duration = Math.max(60, Math.min(s.duration, max));
        return new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build();
    }

    private void mirror(Stroke s) {
        if (!recording || recordPanel == null || overlay != recordPanel || previewing) return;
        previewing = true;
        int token = runToken;
        // Accessibility overlays are trusted; while NOT_TOUCHABLE the target app receives gestures.
        overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        windows.updateViewLayout(overlay, overlayParams);
        handler.postDelayed(() -> {
            if (!recording || token != runToken) return;
            GestureDescription gesture = toGesture(s);
            boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { handler.postDelayed(() -> resumeRecording(token), 100); }
                @Override public void onCancelled(GestureDescription g) {
                    handler.postDelayed(() -> resumeRecording(token), 100);
                    toast("터치가 취소됐습니다. 해당 동작을 다시 녹화하세요.");
                }
            }, handler);
            if (!accepted) { resumeRecording(token); toast("이 동작을 아래 앱에 실행하지 못했습니다."); }
        }, 120);
    }

    private void resumeRecording(int token) {
        if (recording && token == runToken && overlay == recordPanel && overlayParams != null) {
            overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            windows.updateViewLayout(overlay, overlayParams);
        }
        previewing = false;
    }

    public void stop() { recording = false; previewing = false; recordPanel = null; playing = false; ++runToken; removeOverlay(); }
    public void clearRecording() { stop(); strokes.clear(); write(); }

    private void show(View view, int width, int height, int gravity) {
        removeOverlay();
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            -3);
        params.gravity = gravity;
        windows.addView(view, params);
        overlay = view;
        overlayParams = params;
    }
    private void removeOverlay() {
        if (overlay != null && windows != null) { windows.removeView(overlay); overlay = null; overlayParams = null; }
    }
    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    private class DrawView extends View {
        private final Paint pen = new Paint(3);
        private final Path line = new Path();
        private Stroke current;
        DrawView(Context context) {
            super(context);
            pen.setColor(Color.rgb(35, 160, 255));
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(7f);
            setBackgroundColor(0x25000000);
        }
        @Override protected void onDraw(Canvas canvas) { super.onDraw(canvas); canvas.drawPath(line, pen); }
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (previewing) return true;
            int action = event.getActionMasked();
            long now = SystemClock.uptimeMillis();
            float x = event.getRawX(), y = event.getRawY();
            if (action == MotionEvent.ACTION_DOWN) {
                if (strokes.size() >= MAX_STROKES) { toast("최대 200개 동작까지 저장됩니다."); return true; }
                current = new Stroke();
                current.start = now - recordingStart;
                current.points.add(new Point(x, y, 0));
                line.moveTo(event.getX(), event.getY());
                invalidate();
                return true;
            }
            if (current == null) return true;
            if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                Point previous = current.points.get(current.points.size() - 1);
                long time = now - recordingStart - current.start;
                if (action == MotionEvent.ACTION_UP || (time - previous.ms >= 12 && Math.hypot(x - previous.x, y - previous.y) >= 2)) {
                    current.points.add(new Point(x, y, time));
                    line.lineTo(event.getX(), event.getY());
                    invalidate();
                }
                if (action == MotionEvent.ACTION_UP) {
                    current.duration = Math.max(1, time);
                    if (current.duration <= GestureDescription.getMaxGestureDuration()) {
                        Stroke finished = current;
                        strokes.add(finished);
                        handler.post(() -> mirror(finished));
                    }
                    else toast("너무 긴 드래그는 저장되지 않았습니다.");
                    current = null;
                }
                return true;
            }
            if (action == MotionEvent.ACTION_CANCEL) { current = null; return true; }
            return true;
        }
    }

    private void write() {
        JSONArray all = new JSONArray();
        try {
            for (Stroke s : strokes) {
                JSONObject item = new JSONObject().put("start", s.start).put("duration", s.duration);
                JSONArray path = new JSONArray();
                for (Point p : s.points) path.put(new JSONArray().put(p.x).put(p.y).put(p.ms));
                all.put(item.put("path", path));
            }
            getSharedPreferences("motion", MODE_PRIVATE).edit().putString(KEY, all.toString()).apply();
        } catch (JSONException e) { toast("저장 실패"); }
    }
    private void read() {
        strokes.clear();
        try {
            JSONArray all = new JSONArray(getSharedPreferences("motion", MODE_PRIVATE).getString(KEY, "[]"));
            for (int i = 0; i < Math.min(all.length(), MAX_STROKES); i++) {
                JSONObject item = all.getJSONObject(i);
                Stroke s = new Stroke();
                s.start = item.getLong("start"); s.duration = item.getLong("duration");
                JSONArray path = item.getJSONArray("path");
                for (int j = 0; j < path.length(); j++) {
                    JSONArray p = path.getJSONArray(j);
                    s.points.add(new Point((float)p.getDouble(0), (float)p.getDouble(1), p.getLong(2)));
                }
                if (!s.points.isEmpty() && s.duration > 0 && s.duration <= GestureDescription.getMaxGestureDuration()) strokes.add(s);
            }
        } catch (JSONException e) { strokes.clear(); }
    }
}
