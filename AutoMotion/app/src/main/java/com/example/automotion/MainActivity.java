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
    private LinearLayout recordingList;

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
        hint.setText("녹화를 누를 때마다 새 녹화가 따로 만들어집니다. 손을 뗄 때마다 자동 저장됩니다. ‘저장·종료’ 후 아래 목록에서 원하는 녹화만 실행하세요.");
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
        add(box, "중지", v -> { if (MotionService.instance != null) MotionService.instance.stop(); });
        TextView savedTitle = new TextView(this);
        savedTitle.setText("3. 저장된 녹화에서 하나 선택해 실행");
        savedTitle.setTextSize(18);
        box.addView(savedTitle);
        recordingList = new LinearLayout(this);
        recordingList.setOrientation(LinearLayout.VERTICAL);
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
        java.util.List<RecordingStore.Entry> saved = RecordingStore.list(this);
        if (status != null) status.setText("오토모션 · " + (MotionService.instance == null ? "접근성 서비스 꺼짐" : "접근성 서비스 켜짐")
            + "\n저장된 녹화: " + saved.size() + "개");
        if (recordingList == null) return;
        recordingList.removeAllViews();
        if (saved.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("아직 저장된 녹화가 없습니다.");
            recordingList.addView(empty);
        }
        for (RecordingStore.Entry entry : saved) {
            TextView title = new TextView(this);
            title.setText(entry.name + " · 동작 " + entry.steps + "개");
            title.setTextSize(16);
            recordingList.addView(title);
            add(recordingList, "▶ 이 녹화 실행", v -> play(entry.id));
            add(recordingList, "이 녹화 삭제", v -> new AlertDialog.Builder(this)
                .setMessage(entry.name + "을(를) 삭제할까요?")
                .setNegativeButton("취소", null)
                .setPositiveButton("삭제", (dialog, which) -> {
                    if (MotionService.instance == null || !MotionService.instance.deleteRecording(entry.id)) toast("삭제하지 못했습니다.");
                    refresh();
                }).show());
        }
    }

    private void play(long id) {
        MotionService service = MotionService.instance;
        if (service == null) { toast("접근성 서비스에서 이 앱의 터치 재생을 켜세요."); return; }
        int count = -1;
        if (!infinite.isChecked()) {
            try { count = Integer.parseInt(repeats.getText().toString()); }
            catch (NumberFormatException e) { toast("반복 횟수를 숫자로 입력하세요."); return; }
            if (count < 1 || count > 100) { toast("반복 횟수는 1~100입니다."); return; }
        }
        service.play(id, count);
        moveTaskToBack(true);
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
