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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads card text with Korean+Latin OCR and rejects numbers without nearby card-position context. */
final class CardInspector {
    static final class Card {
        final String name, grade, overall;
        Card(String name, String grade, String overall) { this.name = name; this.grade = grade; this.overall = overall; }
        boolean isTarget() {
            return Integer.parseInt(overall) >= 76
                && (grade.equals("시그니처") || grade.equals("임팩트") || grade.equals("초록 등급")
                    || grade.equals("핑크 등급"));
        }
        String display() { return name + " · " + grade + " · OVR " + overall; }
    }
    interface Callback { void onResult(List<Card> cards, String error); }
    private static final Pattern OVR = Pattern.compile("(?<![\\d.])([5-9]\\d)(?![\\d.])");
    private static final Pattern POSITION = Pattern.compile("(?i)(?<![A-Z0-9])(1B|2B|3B|SS|LF|CF|RF|DH|SP|RP|CP|OF|IF|C)(?![A-Z0-9])");

    static void inspect(Bitmap frame, Callback callback) {
        com.google.mlkit.vision.text.TextRecognizer recognizer =
            TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
        Task<Text> task = recognizer.process(InputImage.fromBitmap(frame, 0));
        task.addOnSuccessListener(result -> {
            try { callback.onResult(parse(result, frame.getWidth(), frame.getHeight()), null); }
            finally { recognizer.close(); }
        }).addOnFailureListener(error -> {
            recognizer.close();
            callback.onResult(new ArrayList<>(), "화면 글자 인식 실패");
        });
    }

    private static List<Card> parse(Text text, int width, int height) {
        List<Text.Line> lines = new ArrayList<>();
        for (Text.TextBlock block : text.getTextBlocks()) lines.addAll(block.getLines());
        List<Card> cards = new ArrayList<>();
        for (Text.Line ovrLine : lines) {
            Matcher matcher = OVR.matcher(ovrLine.getText());
            if (!matcher.find()) continue;
            String number = matcher.group(1);
            Rect ovrBox = ovrLine.getBoundingBox();
            if (ovrBox == null) continue;
            if (!hasNearbyPosition(lines, ovrLine, ovrBox, width, height)) continue;

            // Name is usually printed along the bottom edge of the same card.
            String name = nearestName(lines, ovrLine, ovrBox, width, height);
            // Grade marks are read from words on that card, not guessed from stars/background.
            String grade = nearestGrade(lines, ovrBox, width, height);
            cards.add(new Card(name, grade, number));
        }
        return cards;
    }

    private static boolean hasNearbyPosition(List<Text.Line> lines, Text.Line numberLine, Rect numberBox, int width, int height) {
        if (POSITION.matcher(numberLine.getText()).find()) return true;
        for (Text.Line line : lines) {
            if (line == numberLine || !POSITION.matcher(line.getText()).find()) continue;
            Rect box = line.getBoundingBox();
            if (box == null) continue;
            if (Math.abs(box.centerX() - numberBox.centerX()) <= width * .07
                && Math.abs(box.centerY() - numberBox.centerY()) <= height * .035) return true;
        }
        return false;
    }
    private static String nearestName(List<Text.Line> lines, Text.Line ovrLine, Rect ovr, int width, int height) {
        Text.Line best = null; double bestScore = Double.MAX_VALUE;
        for (Text.Line line : lines) {
            Rect b = line.getBoundingBox(); if (b == null || line == ovrLine) continue;
            String value = line.getText().trim();
            if (value.length() < 2 || value.matches(".*\\d{2,}.*") || looksLikeGrade(value)) continue;
            // Card name is in the same card column and below its OVR.
            if (b.centerX() < ovr.centerX() - width * .075 || b.centerX() > ovr.centerX() + width * .075) continue;
            if (b.top < ovr.bottom + height * .015 || b.top > ovr.bottom + height * .24) continue;
            double score = Math.abs(b.centerX() - ovr.centerX()) / (double)width + Math.abs(b.top - ovr.bottom) / (double)height;
            if (score < bestScore) { best = line; bestScore = score; }
        }
        return best == null ? "이름 판독 불가" : best.getText().trim();
    }
    private static boolean looksLikeGrade(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        return s.contains("signature") || s.contains("시그니처") || s.contains("impact") || s.contains("임팩트")
            || s.contains("prime") || s.contains("프라임")
            || s.contains("legend") || s.contains("레전드") || s.contains("live") || s.contains("라이브")
            || s.contains("season") || s.contains("시즌") || s.contains("all-star") || s.contains("올스타");
    }
    private static String nearestGrade(List<Text.Line> lines, Rect ovr, int width, int height) {
        Text.Line best = null; double bestScore = Double.MAX_VALUE;
        for (Text.Line line : lines) {
            Rect b = line.getBoundingBox(); if (b == null || !looksLikeGrade(line.getText())) continue;
            if (Math.abs(b.centerX() - ovr.centerX()) > width * .12 || Math.abs(b.centerY() - ovr.centerY()) > height * .20) continue;
            double score = Math.abs(b.centerX() - ovr.centerX()) / (double)width + Math.abs(b.centerY() - ovr.centerY()) / (double)height;
            if (score < bestScore) { best = line; bestScore = score; }
        }
        if (best == null) return "등급 판독 불가";
        String s = best.getText().toLowerCase(Locale.ROOT);
        if (s.contains("signature") || s.contains("시그니처")) return "시그니처";
        if (s.contains("impact") || s.contains("임팩트")) return "임팩트";
        if (s.contains("green") || s.contains("초록")) return "초록 등급";
        if (s.contains("pink") || s.contains("핑크")) return "핑크 등급";
        return best.getText().trim();
    }
}
