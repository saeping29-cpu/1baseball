package com.example.automotion;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.android.gms.tasks.Task;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Conservative screen decisions for the two lineup exchange screens. */
final class SwapInspector {
    enum Kind { LINEUP, EXCHANGE, WAIT, UNKNOWN }
    static final class Decision {
        final Kind kind;
        final Rect tap;
        final String reason;
        Decision(Kind kind, Rect tap, String reason) {
            this.kind = kind; this.tap = tap; this.reason = reason;
        }
    }
    interface Callback { void onResult(Decision decision); }

    static void inspect(Bitmap bitmap, Callback callback) {
        com.google.mlkit.vision.text.TextRecognizer reader =
            TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
        Task<Text> task = reader.process(InputImage.fromBitmap(bitmap, 0));
        task.addOnSuccessListener(text -> {
            try { callback.onResult(decide(bitmap, text)); }
            finally { reader.close(); }
        }).addOnFailureListener(error -> {
            reader.close();
            callback.onResult(new Decision(Kind.UNKNOWN, null, "글자를 읽지 못했습니다"));
        });
    }

    private static Decision decide(Bitmap image, Text text) {
        List<Text.Line> lines = new ArrayList<>();
        StringBuilder all = new StringBuilder();
        for (Text.TextBlock block : text.getTextBlocks())
            for (Text.Line line : block.getLines()) {
                lines.add(line); all.append(line.getText()).append(' ');
            }
        String screen = all.toString().toLowerCase(Locale.ROOT);
        if (screen.contains("네트워크") || screen.contains("로딩") || screen.contains("loading"))
            return new Decision(Kind.WAIT, null, "로딩 중");
        int w = image.getWidth(), h = image.getHeight();
        if (screen.contains("교체할 선수") && screen.contains("보관 선수")) {
            // The comparison screen has the lineup Impact on the left and stored cards below.
            // Only pick a stored card when exactly one card-like region is visible below the header.
            List<Rect> candidates = new ArrayList<>();
            for (Text.Line line : lines) {
                Rect box = line.getBoundingBox();
                if (box == null || box.centerY() < h * .48 || box.centerY() > h * .94) continue;
                if (!line.getText().matches(".*(?<!\\d)[5-9]\\d(?!\\d).*")) continue;
                if (box.centerX() < w * .12 || box.centerX() > w * .88) continue;
                candidates.add(box);
            }
            if (candidates.size() == 1)
                return new Decision(Kind.EXCHANGE, candidates.get(0), "보관 선수 1명 확인");
            return new Decision(Kind.EXCHANGE, null, "보관 선수 선택이 불확실함");
        }
        if (screen.contains("자동 교체") && screen.contains("타순 변경")) {
            // A green Impact frame is distinctive in the supplied lineup screenshot.
            // Require one dominant green card area to avoid swapping an unrelated player.
            int left = (int)(w * .20), right = (int)(w * .80);
            int top = (int)(h * .06), bottom = (int)(h * .48);
            long sx = 0, sy = 0; int count = 0;
            int minX = w, maxX = 0, minY = h, maxY = 0;
            for (int y = top; y < bottom; y += 4) for (int x = left; x < right; x += 4) {
                int pixel = image.getPixel(x, y);
                int r = (pixel >> 16) & 255, g = (pixel >> 8) & 255, b = pixel & 255;
                if (g > 90 && g > r * 1.30 && g > b * 1.10) {
                    sx += x; sy += y; count++;
                    minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y); maxY = Math.max(maxY, y);
                }
            }
            if (count >= 80 && maxX - minX < w * .14 && maxY - minY < h * .32)
                return new Decision(Kind.LINEUP, new Rect((int)(sx / count), (int)(sy / count),
                    (int)(sx / count) + 1, (int)(sy / count) + 1), "초록 임팩트 카드 위치 확인");
            return new Decision(Kind.LINEUP, null, "임팩트 카드 위치가 불확실함");
        }
        return new Decision(Kind.UNKNOWN, null, "교체 화면을 찾지 못했습니다");
    }
}
