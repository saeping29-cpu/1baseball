package com.example.automotion;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView status;
    private EditText repeats;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(28, 36, 28, 28);
        status = new TextView(this);
        status.setTextSize(18);
        box.addView(status);
        add(box, "1. 접근성 서비스 켜기", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        add(box, "2. 화면 위에서 동작 녹화", v -> {
            MotionService service = MotionService.instance;
            if (service == null) { toast("먼저 접근성 서비스에서 오토모션을 켜세요."); return; }
            service.recordAfterDelay();
            moveTaskToBack(true);
        });
        TextView hint = new TextView(this);
        hint.setText("녹화를 누른 뒤 4초 안에 대상 앱을 여세요. 손을 떼면 녹화한 동작이 아래 앱에도 실행됩니다. 원하는 화면을 확인하며 다음 동작을 그린 뒤 ‘녹화 완료’를 누르세요.");
        box.addView(hint);
        repeats = new EditText(this);
        repeats.setInputType(2);
        repeats.setSingleLine(true);
        repeats.setText("1");
        repeats.setHint("반복 횟수: 1~100");
        box.addView(repeats);
        add(box, "3. 2초 뒤 재생", v -> {
            MotionService service = MotionService.instance;
            if (service == null) { toast("접근성 서비스를 켜세요."); return; }
            int count;
            try { count = Integer.parseInt(repeats.getText().toString()); }
            catch (NumberFormatException e) { toast("반복 횟수를 숫자로 입력하세요."); return; }
            if (count < 1 || count > 100) { toast("반복 횟수는 1~100입니다."); return; }
            if (!service.hasRecording()) { toast("먼저 동작을 녹화하세요."); return; }
            service.play(count);
            moveTaskToBack(true);
        });
        add(box, "중지", v -> { if (MotionService.instance != null) MotionService.instance.stop(); });
        add(box, "녹화 삭제", v -> {
            if (MotionService.instance != null) MotionService.instance.clearRecording();
            refresh();
        });
        box.setGravity(Gravity.TOP);
        setContentView(box);
    }

    private void add(LinearLayout parent, String label, View.OnClickListener callback) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(callback);
        parent.addView(button);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    private void refresh() {
        if (status != null) status.setText("오토모션 · " + (MotionService.instance == null ? "접근성 서비스 꺼짐" : "접근성 서비스 켜짐")
            + "\n저장된 동작: " + MotionService.savedCount(this) + "개");
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
