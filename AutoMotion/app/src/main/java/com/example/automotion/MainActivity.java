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
import java.io.OutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public class MainActivity extends Activity {
    private TextView status;
    private EditText repeats;
    private CheckBox infinite;
    private LinearLayout recordingList;
    private long pendingExportId = -1;
    private static final int EXPORT_JSON = 501;
    private static final int IMPORT_JSON = 502;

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
        TextView verifyHint = new TextView(this);
        verifyHint.setText("빠른 재생: 동작 0.5초 뒤 화면 픽셀 3% 이상 변경 확인. 미달이면 0.5초 뒤 같은 동작 재시도. ■ 중지로 언제든 멈춤.");
        box.addView(verifyHint);
        add(box, "중지", v -> { if (MotionService.instance != null) MotionService.instance.stop(); });
        add(box, "녹화 JSON 파일 가져오기", v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
            startActivityForResult(intent, IMPORT_JSON);
        });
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
            add(recordingList, "녹화 추출 (JSON 파일)", v -> export(entry.id));
            LinearLayout parts = new LinearLayout(this);
            parts.setOrientation(LinearLayout.VERTICAL);
            parts.setVisibility(View.GONE);
            recordingList.addView(parts);
            add(recordingList, "동작 목록 보기 · 교체", v -> {
                if (parts.getVisibility() == View.VISIBLE) { parts.setVisibility(View.GONE); return; }
                parts.removeAllViews();
                List<String> labels = RecordingStore.stepLabels(this, entry.id);
                for (int i = 0; i < labels.size(); i++) {
                    final int index = i;
                    add(parts, "교체: " + labels.get(i), stepView -> replace(entry.id, index));
                }
                if (labels.isEmpty()) {
                    TextView empty = new TextView(this);
                    empty.setText("동작이 없습니다.");
                    parts.addView(empty);
                }
                parts.setVisibility(View.VISIBLE);
            });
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
        if (service.play(id, count)) moveTaskToBack(true);
    }

    private void replace(long id, int index) {
        MotionService service = MotionService.instance;
        if (service == null) { toast("이 앱의 접근성 서비스를 먼저 켜세요."); return; }
        service.replaceAfterDelay(id, index);
        moveTaskToBack(true);
    }

    private void export(long id) {
        pendingExportId = id;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(Intent.EXTRA_TITLE, "automotion-" + id + ".json");
        startActivityForResult(intent, EXPORT_JSON);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == IMPORT_JSON) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            try (InputStream input = getContentResolver().openInputStream(data.getData());
                 ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                if (input == null) throw new java.io.IOException("파일을 열 수 없습니다.");
                byte[] chunk = new byte[8192];
                int read;
                while ((read = input.read(chunk)) != -1) {
                    if (buffer.size() + read > 10_000_000) throw new java.io.IOException("파일이 너무 큽니다.");
                    buffer.write(chunk, 0, read);
                }
                boolean imported = RecordingStore.importJson(this, new String(buffer.toByteArray(), StandardCharsets.UTF_8));
                toast(imported ? "녹화를 별도 항목으로 가져왔습니다." : "지원하지 않는 녹화 파일입니다.");
                refresh();
            } catch (java.io.IOException e) { toast("녹화 파일을 읽지 못했습니다."); }
            return;
        }
        if (requestCode != EXPORT_JSON) return;
        long id = pendingExportId;
        pendingExportId = -1;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String json = RecordingStore.exportJson(this, id);
        if (json == null) { toast("녹화를 찾지 못했습니다."); return; }
        try (OutputStream output = getContentResolver().openOutputStream(data.getData())) {
            if (output == null) throw new java.io.IOException("파일을 열 수 없습니다.");
            output.write(json.getBytes(StandardCharsets.UTF_8));
            toast("녹화 JSON 파일을 저장했습니다.");
        } catch (java.io.IOException e) { toast("녹화 파일 저장에 실패했습니다."); }
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
