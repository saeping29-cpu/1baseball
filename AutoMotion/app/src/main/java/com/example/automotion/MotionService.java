package com.example.automotion;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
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
    private TextView recordStatus;
    private boolean recording;
    private boolean previewing;
    private final List<Stroke> strokes = new ArrayList<>();
    private long recordingStart;
    private boolean playing;
    private int runToken;
    private static final String KEY = "recording";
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
    public static String savedSummary(Context context) {
        try {
            JSONArray all = new JSONArray(context.getSharedPreferences("motion", MODE_PRIVATE).getString(KEY, "[]"));
            if (all.length() == 0) return "저장된 녹화가 없습니다. 먼저 화면 위에서 동작을 녹화하세요.";
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < all.length(); i++) {
                JSONObject stroke = all.getJSONObject(i);
                JSONArray points = stroke.getJSONArray("path");
                if (points.length() == 0) continue;
                JSONArray start = points.getJSONArray(0);
                JSONArray end = points.getJSONArray(points.length() - 1);
                float dx = (float) (end.getDouble(0) - start.getDouble(0));
                float dy = (float) (end.getDouble(1) - start.getDouble(1));
                String kind = Math.hypot(dx, dy) < 10 ? "탭" : "드래그";
                result.append(i + 1).append(". ").append(kind).append(" (")
                    .append(Math.round(start.getDouble(0))).append(", ").append(Math.round(start.getDouble(1)))
                    .append(") → (").append(Math.round(end.getDouble(0))).append(", ")
                    .append(Math.round(end.getDouble(1))).append(") · ")
                    .append(stroke.getLong("duration")).append("ms\n");
            }
            return result.toString();
        } catch (JSONException e) { return "저장된 녹화를 읽지 못했습니다."; }
    }
    public boolean hasRecording() { return !strokes.isEmpty(); }

    public void recordAfterDelay() {
        stop();
        int token = ++runToken;
        toast("4초 안에 대상 앱을 여세요.");
        handler.postDelayed(() -> { if (token == runToken) startRecording(); }, 4000);
    }

    public void startRecording() {
        stop();
        if (strokes.size() >= MAX_STROKES) { toast("200개가 저장돼 있습니다. 삭제 후 다시 녹화하세요."); return; }
        recording = true;
        long previousEnd = strokes.isEmpty() ? 0 : strokes.get(strokes.size() - 1).start
            + strokes.get(strokes.size() - 1).duration + 500;
        recordingStart = SystemClock.uptimeMillis() - previousEnd;
        FrameLayout panel = new FrameLayout(this);
        recordPanel = panel;
        DrawView pad = new DrawView(this);
        panel.addView(pad, new FrameLayout.LayoutParams(-1, -1));
        recordStatus = new TextView(this);
        recordStatus.setText("자동 저장: " + strokes.size() + "/200개");
        recordStatus.setTextSize(16);
        recordStatus.setTextColor(Color.BLACK);
        recordStatus.setBackgroundColor(0xDDFFFFFF);
        recordStatus.setPadding(12, 10, 12, 10);
        FrameLayout.LayoutParams counter = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        counter.setMargins(16, 16, 0, 0);
        panel.addView(recordStatus, counter);
        Button done = new Button(this);
        done.setText("저장·종료");
        done.setOnClickListener(v -> {
            recording = false;
            recordPanel = null;
            recordStatus = null;
            removeOverlay();
            if (write()) toast("동작 " + strokes.size() + "개 저장됨. 앱으로 돌아가 재생하세요.");
            else toast("저장에 실패했습니다. 저장 공간을 확인하세요.");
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
            if (times != -1 && round + 1 >= times) { stop(); toast("재생 완료"); return; }
            int nextRound = times == -1 ? 0 : round + 1;
            handler.postDelayed(() -> dispatch(0, nextRound, times, token), 500);
            return;
        }
        Stroke s = strokes.get(index);
        GestureDescription gesture = toGesture(s);
        long gap = index == 0 ? (round == 0 ? s.start : 0) : Math.max(0, s.start - strokes.get(index - 1).start - strokes.get(index - 1).duration);
        handler.postDelayed(() -> {
            if (!playing || token != runToken) return;
            boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { dispatch(index + 1, round, times, token); }
                @Override public void onCancelled(GestureDescription g) { if (token == runToken) { stop(); toast("동작이 취소되어 재생을 멈췄습니다."); } }
            }, handler);
            if (!accepted) { stop(); toast("터치를 실행할 수 없습니다."); }
        }, Math.min(gap, 30000));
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

    public void stop() { recording = false; previewing = false; recordPanel = null; recordStatus = null; playing = false; ++runToken; removeOverlay(); }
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
                        boolean saved = write();
                        if (recordStatus != null) recordStatus.setText(saved ? "자동 저장: " + strokes.size() + "/200개" : "저장 실패 · 저장 공간 확인");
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

    private boolean write() {
        JSONArray all = new JSONArray();
        try {
            for (Stroke s : strokes) {
                JSONObject item = new JSONObject().put("start", s.start).put("duration", s.duration);
                JSONArray path = new JSONArray();
                for (Point p : s.points) path.put(new JSONArray().put(p.x).put(p.y).put(p.ms));
                all.put(item.put("path", path));
            }
            return getSharedPreferences("motion", MODE_PRIVATE).edit().putString(KEY, all.toString()).commit();
        } catch (JSONException e) { return false; }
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
