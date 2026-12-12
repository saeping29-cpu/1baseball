package com.example.automotion;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView status;
    private EditText repeats;
    private CheckBox infinite;
    private TextView recordingList;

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
        hint.setText("녹화를 누른 뒤 4초 안에 대상 앱을 여세요. 손을 뗄 때마다 자동 저장되며, 아래 앱에도 동작이 실행됩니다. ‘저장·종료’를 눌러 마칩니다.");
        box.addView(hint);
        repeats = new EditText(this);
        repeats.setInputType(2);
        repeats.setSingleLine(true);
        repeats.setText("1");
        repeats.setHint("반복 횟수: 1~100");
        box.addView(repeats);
        infinite = new CheckBox(this);
        infinite.setText("무한 반복 (화면의 ■ 중지로 종료)");
        infinite.setChecked(getPreferences(MODE_PRIVATE).getBoolean("infinite", false));
        repeats.setEnabled(!infinite.isChecked());
        infinite.setOnCheckedChangeListener((button, checked) -> {
            repeats.setEnabled(!checked);
            getPreferences(MODE_PRIVATE).edit().putBoolean("infinite", checked).apply();
        });
        box.addView(infinite);
        add(box, "3. 저장 녹화 실행 (2초 뒤)", v -> {
            MotionService service = MotionService.instance;
            if (service == null) { toast("접근성 서비스를 켜세요."); return; }
            int count = -1;
            if (!infinite.isChecked()) {
                try { count = Integer.parseInt(repeats.getText().toString()); }
                catch (NumberFormatException e) { toast("반복 횟수를 숫자로 입력하세요."); return; }
                if (count < 1 || count > 100) { toast("반복 횟수는 1~100입니다."); return; }
            }
            if (!service.hasRecording()) { toast("먼저 동작을 녹화하세요."); return; }
            service.play(count);
            moveTaskToBack(true);
        });
        add(box, "중지", v -> { if (MotionService.instance != null) MotionService.instance.stop(); });
        add(box, "녹화 삭제", v -> new AlertDialog.Builder(this)
            .setMessage("이 앱에 저장된 녹화를 삭제할까요?")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제", (dialog, which) -> {
                if (MotionService.instance != null) MotionService.instance.clearRecording();
                refresh();
            }).show());
        TextView savedTitle = new TextView(this);
        savedTitle.setText("저장된 녹화 동작");
        savedTitle.setTextSize(18);
        box.addView(savedTitle);
        recordingList = new TextView(this);
        recordingList.setTextSize(14);
        box.addView(recordingList);
        box.setGravity(Gravity.TOP);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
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
        if (recordingList != null) recordingList.setText(MotionService.savedSummary(this));
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
