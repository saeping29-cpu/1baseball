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
    private boolean replacing;
    private long replaceId = -1;
    private int replaceIndex = -1;
    private final List<Stroke> strokes = new ArrayList<>();
    private final List<Stroke> playbackStrokes = new ArrayList<>();
    private long recordingId = -1;
    private long recordingStart;
    private boolean playing;
    private int runToken;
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
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { stop(); }
    @Override public void onDestroy() { stop(); instance = null; super.onDestroy(); }

    public void recordAfterDelay() {
        stop();
        int token = ++runToken;
        toast("4초 안에 대상 앱을 여세요.");
        handler.postDelayed(() -> { if (token == runToken) startRecording(); }, 4000);
    }

    public void replaceAfterDelay(long id, int index) {
        if (index < 0 || index >= RecordingStore.steps(this, id).length()) {
            toast("교체할 동작을 찾지 못했습니다."); return;
        }
        stop();
        int token = ++runToken;
        toast("4초 안에 대상 화면을 여세요. 한 동작을 그리면 교체됩니다.");
        handler.postDelayed(() -> {
            if (token != runToken) return;
            replacing = true;
            replaceId = id;
            replaceIndex = index;
            recording = true;
            recordingStart = SystemClock.uptimeMillis();
            showCaptureOverlay();
        }, 4000);
    }

    public void startRecording() {
        stop();
        strokes.clear();
        recordingId = RecordingStore.create(this);
        if (recordingId < 0) { toast("새 녹화를 저장할 수 없습니다. 저장 공간을 확인하세요."); return; }
        recording = true;
        recordingStart = SystemClock.uptimeMillis();
        showCaptureOverlay();
    }

    private void showCaptureOverlay() {
        FrameLayout panel = new FrameLayout(this);
        recordPanel = panel;
        DrawView pad = new DrawView(this);
        panel.addView(pad, new FrameLayout.LayoutParams(-1, -1));
        recordStatus = new TextView(this);
        recordStatus.setText(replacing ? "교체할 동작 1개를 그리세요" : "새 녹화 자동 저장: 0/200개");
        recordStatus.setTextSize(16);
        recordStatus.setTextColor(Color.BLACK);
        recordStatus.setBackgroundColor(0xDDFFFFFF);
        recordStatus.setPadding(12, 10, 12, 10);
        FrameLayout.LayoutParams counter = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        counter.setMargins(16, 16, 0, 0);
        panel.addView(recordStatus, counter);
        Button done = new Button(this);
        done.setText(replacing ? "교체 취소" : "저장·종료");
        done.setOnClickListener(v -> {
            if (replacing) { stop(); toast("교체를 취소했습니다."); return; }
            recording = false;
            recordPanel = null;
            recordStatus = null;
            removeOverlay();
            if (write()) toast("새 녹화에 동작 " + strokes.size() + "개 저장됨.");
            else toast("저장에 실패했습니다. 저장 공간을 확인하세요.");
            recordingId = -1;
        });
        FrameLayout.LayoutParams controls = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        controls.setMargins(0, 16, 16, 0);
        panel.addView(done, controls);
        show(panel, -1, -1, Gravity.TOP | Gravity.START);
        toast(replacing ? "한 동작을 그리면 해당 부분만 교체됩니다." : "손을 뗄 때마다 아래 앱에도 동작이 실행됩니다.");
    }

    public boolean play(long id, int times) {
        List<Stroke> selected = parse(RecordingStore.steps(this, id));
        if (selected.isEmpty()) { toast("이 녹화에는 실행할 동작이 없습니다."); return false; }
        stop();
        playbackStrokes.addAll(selected);
        playing = true;
        int token = ++runToken;
        Button stop = new Button(this);
        stop.setText("■ 중지");
        stop.setOnClickListener(v -> stop());
        show(stop, -2, -2, Gravity.TOP | Gravity.START);
        handler.postDelayed(() -> dispatch(0, 0, times, token), 2000);
        return true;
    }

    private void dispatch(int index, int round, int times, int token) {
        if (!playing || token != runToken) return;
        if (index == playbackStrokes.size()) {
            if (times != -1 && round + 1 >= times) { stop(); toast("재생 완료"); return; }
            int nextRound = round == Integer.MAX_VALUE ? 1 : round + 1;
            handler.postDelayed(() -> dispatch(0, nextRound, times, token), 500);
            return;
        }
        Stroke s = playbackStrokes.get(index);
        GestureDescription gesture = toGesture(s);
        long gap = index == 0 ? (round == 0 ? s.start : 0) : Math.max(0, s.start - playbackStrokes.get(index - 1).start - playbackStrokes.get(index - 1).duration);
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

    public void stop() { recording = false; previewing = false; replacing = false; replaceId = -1; replaceIndex = -1; recordPanel = null; recordStatus = null; playing = false; playbackStrokes.clear(); ++runToken; removeOverlay(); }
    public boolean deleteRecording(long id) {
        stop();
        if (recordingId == id) { recordingId = -1; strokes.clear(); }
        return RecordingStore.delete(this, id);
    }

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
                if (!replacing && strokes.size() >= MAX_STROKES) { toast("최대 200개 동작까지 저장됩니다."); return true; }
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
                        if (replacing) {
                            boolean saved = replace(finished);
                            current = null;
                            stop();
                            toast(saved ? "선택한 동작만 교체했습니다." : "교체 저장에 실패했습니다.");
                            return true;
                        }
                        strokes.add(finished);
                        boolean saved = write();
                        if (recordStatus != null) recordStatus.setText(saved ? "새 녹화 자동 저장: " + strokes.size() + "/200개" : "저장 실패 · 저장 공간 확인");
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
                all.put(item.put("path", serializePath(s)));
            }
            return recordingId >= 0 && RecordingStore.saveSteps(this, recordingId, all);
        } catch (JSONException e) { return false; }
    }
    private JSONArray serializePath(Stroke s) throws JSONException {
        JSONArray path = new JSONArray();
        for (Point p : s.points) path.put(new JSONArray().put(p.x).put(p.y).put(p.ms));
        return path;
    }
    private boolean replace(Stroke replacement) {
        try { return RecordingStore.replaceStep(this, replaceId, replaceIndex, serializePath(replacement), replacement.duration); }
        catch (JSONException e) { return false; }
    }
    private List<Stroke> parse(JSONArray all) {
        List<Stroke> result = new ArrayList<>();
        try {
            for (int i = 0; i < Math.min(all.length(), MAX_STROKES); i++) {
                JSONObject item = all.getJSONObject(i);
                Stroke s = new Stroke();
                s.start = item.getLong("start"); s.duration = item.getLong("duration");
                JSONArray path = item.getJSONArray("path");
                for (int j = 0; j < path.length(); j++) {
                    JSONArray p = path.getJSONArray(j);
                    s.points.add(new Point((float)p.getDouble(0), (float)p.getDouble(1), p.getLong(2)));
                }
                if (!s.points.isEmpty() && s.duration > 0 && s.duration <= GestureDescription.getMaxGestureDuration()) result.add(s);
            }
        } catch (JSONException ignored) { result.clear(); }
        return result;
    }
}
