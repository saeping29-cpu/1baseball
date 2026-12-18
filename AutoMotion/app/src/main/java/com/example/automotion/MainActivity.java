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
        add(box, "2. 녹화 시작 · 게임 위에 녹화창 표시", v -> {
            MotionService service = MotionService.instance;
            if (service == null) { toast("먼저 접근성 서비스에서 오토모션을 켜세요."); return; }
            service.recordAfterDelay();
            moveTaskToBack(true);
        });
        add(box, "녹화 종료 · 저장하고 이 앱으로 돌아오기", v -> {
            MotionService service = MotionService.instance;
            if (service == null || !service.isRecording()) { toast("녹화창의 저장 버튼을 눌러 종료하세요."); return; }
            service.stopRecordingAndReturn();
        });
        TextView hint = new TextView(this);
        hint.setText("앱에서 녹화 시작을 누르면 게임 위에 녹화창이 표시됩니다. 손을 뗄 때마다 동작이 저장됩니다. 녹화창 또는 이 앱의 녹화 종료 버튼으로 저장하고 돌아오면 아래 목록에 나타납니다.");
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
        verifyHint.setText("빠른 리세 재생: 녹화한 확인 탭은 바로 이어갑니다. 로딩 중 기다리며 결과 카드의 이름·등급·OVR을 화면 위에 표시합니다. OVR 76 이상 초록/시그니처면 중지합니다. 결과 카드에서 멈춘 뒤 초기화는 직접 승인하세요.");
        box.addView(verifyHint);
        TextView pilotHint = new TextView(this);
        pilotHint.setText("화면 판단 자동 진행: 출석 보상은 건너뛰고 프리미엄 스카우트로 이동합니다. 라인업에서 오명진(타자)과 김택연(투수)을 이름으로 확인해 선택하고 X로 닫은 뒤 교체를 진행합니다. 조합은 임팩트 카드 먼저, 일반 카드 2장 다음, 보호권 적용 순서입니다. 일시적 캡처 실패는 자동 중단하지 않고 재시도합니다.");
        box.addView(pilotHint);
        android.widget.RadioGroup deviceMode=new android.widget.RadioGroup(this);
        android.widget.RadioButton tabletMode=new android.widget.RadioButton(this);
        tabletMode.setId(View.generateViewId());
        tabletMode.setText("태블릿 버전");
        android.widget.RadioButton phoneMode=new android.widget.RadioButton(this);
        phoneMode.setId(View.generateViewId());
        phoneMode.setText("스마트폰 버전 · 퀵 버튼 약 1cm 아래");
        deviceMode.addView(tabletMode);
        deviceMode.addView(phoneMode);
        deviceMode.check(getSharedPreferences("device_mode",MODE_PRIVATE).getBoolean("phone",false)
            ? phoneMode.getId() : tabletMode.getId());
        deviceMode.setOnCheckedChangeListener((group,id) ->
            getSharedPreferences("device_mode",MODE_PRIVATE).edit().putBoolean("phone",id==phoneMode.getId()).apply());
        box.addView(deviceMode);
        add(box, "화면 판단 자동 진행 (실험)", v -> {
            MotionService service = MotionService.instance;
            if (service == null) { toast("먼저 접근성 서비스를 켜세요."); return; }
            service.startAutoPilot();
            moveTaskToBack(true);
        });
        add(box, "라인업 카드 화면 판단 · 교체", v -> {
            MotionService service = MotionService.instance;
            if (service == null) { toast("먼저 접근성 서비스를 켜세요."); return; }
            service.startVisualSwap();
            moveTaskToBack(true);
        });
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
            add(recordingList, "▶ 빠른 리세 · 카드 자동판독", v -> chooseReviewStep(entry.id));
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

    private void chooseReviewStep(long id) {
        List<String> labels = RecordingStore.stepLabels(this, id);
        if (labels.isEmpty()) { toast("동작이 없습니다."); return; }
        String[] choices = new String[labels.size()];
        for (int i = 0; i < labels.size(); i++) choices[i] = labels.get(i);
        new AlertDialog.Builder(this)
            .setTitle("리세 녹화 시작 동작 선택")
            .setItems(choices, (dialog, which) -> playWithReview(id, which))
            .setNegativeButton("취소", null).show();
    }

    private void playWithReview(long id, int step) {
        MotionService service = MotionService.instance;
        if (service == null) { toast("접근성 서비스를 켜세요."); return; }
        // Each subsequent cycle requires another choice. Avoid an unreviewed reset loop.
        if (service.playWithReview(id, 1, step)) moveTaskToBack(true);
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
