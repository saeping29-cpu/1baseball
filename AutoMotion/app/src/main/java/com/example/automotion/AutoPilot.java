package com.example.automotion;

import android.graphics.Bitmap;
import android.graphics.Rect;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Screen driven reroll controller. Each action is selected from a newly captured frame. */
final class AutoPilot {
    interface Callback { void onDecision(Decision decision); }
    static final class Decision {
        final String message;
        final Rect tap;
        final boolean wait, stop, resetText, swipe;
        Decision(String message, Rect tap, boolean wait, boolean stop, boolean resetText) {
            this(message,tap,wait,stop,resetText,false);
        }
        Decision(String message, Rect tap, boolean wait, boolean stop, boolean resetText, boolean swipe) {
            this.message=message; this.tap=tap; this.wait=wait; this.stop=stop;
            this.resetText=resetText; this.swipe=swipe;
        }
    }
    private static final Pattern OVR = Pattern.compile("(?<!\\d)([5-9]\\d)(?!\\d)");
    private final com.google.mlkit.vision.text.TextRecognizer reader =
        TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
    void close() { reader.close(); }
    private int stage = 0;
    private int sameScreen = 0;
    private String previous = "";
    private int lastResult = -1;
    private int repeatResult = 0;
    private int unknownFrames = 0;
    private final HashSet<Integer> comboPositions = new HashSet<>();
    private int comboExpected = 0;
    private boolean scoutDone, swapDone;
    private boolean teamTapped;
    private long selectionTapAt, revealTapAt;
    private boolean restartPending;
    private long restartTapAt;
    private boolean introductionSkipped;
    private boolean clubConfirmed;
    private boolean starterCardChosen;
    private boolean impactCardChosen;
    private boolean batterCardChosen;
    private boolean pitcherCardChosen;
    private boolean playerDetailSelected;
    private boolean reserveCardChosen;
    private boolean reserveTapSent;
    private int[] reservePreviewBefore;
    private int[] lineupCardBefore;
    private int swapStableFrames;
    private long replacementActionAt;
    private boolean pitcherTabPending;
    private boolean scoutTenDone;
    private int scoutFreeDone;
    private int scoutScrollCount;
    private int comboCount;
    private boolean comboAwaitingResult;
    private boolean protectionDeselected;
    private boolean protectionTicketChosen;
    private boolean impactProtectionFinished;
    private boolean impactProtectionConfirmSent;
    private long protectionActionAt;
    private long comboActionAt;
    private long lineupCardTapAt;
    private long lineupReplaceTapAt = -1;
    private boolean protectionSlotOpened;
    private boolean comboStarted;
    private boolean teamExclusionVerified;
    private boolean teamExclusionTapPending;
    private long comboHelpLastTapAt = -1;
    private long comboReadyAt = -1;
    private long exclusionTapAt = -1;
    private boolean attendanceSkipped;
    private boolean attendanceClaimed;
    private boolean attendanceRewardOpened;
    private int attendanceOpenAttempts;
    private long attendanceOpenAt;
    private long attendanceRewardAt;
    private int attendanceCloseAttempts;
    private boolean premiumScoutEntered;
    private boolean premiumScoutBottomReached;
    private boolean scoutRevealCardChosen;
    private long scoutAnimationAt = -1;
    private int comboMissingImpactFrames;

    private boolean comboUncertainImpactSeen;

    private boolean matchedNamedTarget;
    private int lineupSwapStep;
    private static final String LINEUP_IMPACT = "오명진";
    private static final String LINEUP_PITCHER = "김택연";
    private static final String[][] TARGETS = {
        {"김도영","가을사나이"}, {"김도영","빅게임헌터"}, {"추신수","빅게임헌터"},
        {"봉중근","빅게임헌터"}, {"구창모","가을사나이"}, {"쿠에바스","빅게임헌터"},
        {"황재균","빅게임헌터"}, {"윤석민","빅게임헌터"}, {"최동원","빅게임헌터"},
        {"조성환","가을사나이"}, {"박찬호","빅게임헌터"}, {"오승환","여름사나이"},
        {"이승엽","빅게임헌터"}, {"곽빈","빅게임헌터"}, {"후라도","가을사나이"}
    };

    void inspect(Bitmap image, Callback callback) {
        reader.process(InputImage.fromBitmap(image, 0)).addOnSuccessListener(result -> {
            callback.onDecision(decide(image, result));
        }).addOnFailureListener(e -> {
            callback.onDecision(wait("화면 글자 인식 재시도"));
        });
    }
    private Decision decide(Bitmap image, Text result) {
        List<Text.Line> lines = new ArrayList<>();
        StringBuilder body = new StringBuilder();
        int w=image.getWidth(), h=image.getHeight();
        for (Text.TextBlock block : result.getTextBlocks()) for (Text.Line line : block.getLines()) {
            Rect box=line.getBoundingBox();
            // Accessibility overlay is captured too. Never interpret our own status as game text.
            if (box != null && w > h && (box.centerX()<gameX(w,h,0f) || box.centerX()>gameX(w,h,1f))) continue;
            String own=line.getText();
            if (own.contains("네트워크/로딩 대기") || own.contains("자동 진행 중지")
                || own.contains("화면 판단 시작")) continue;
            lines.add(line); body.append(line.getText()).append(' ');
        }
        String s = body.toString().toLowerCase(Locale.ROOT);
        String compactText=s.replaceAll("\\s+","");
        // Only arm this shortcut immediately after a scout draw.
        if(scoutAnimationAt>=0) {
            long elapsed=android.os.SystemClock.elapsedRealtime()-scoutAnimationAt;
            if(elapsed>10000 || compactText.contains("공유하기") || hasResultCard(lines,w,h)) {
                scoutAnimationAt=-1;
            } else if(elapsed>=1000 && !compactText.contains("스카우트")
                && !compactText.contains("구매") && !compactText.contains("확인")
                && !compactText.contains("초기화") && !compactText.contains("조합")) {
                Rect light=scoutBrightSpot(image,w,h);
                if(light!=null) {
                    scoutAnimationAt=-1;
                    return new Decision("스카우트 강한 빛 · 1회 터치",light,false,false,false);
                }
            }
        }

        // Do not interpret such text as an account-reset dialog.
        boolean comboScreen=(compactText.contains("조합하기") && (compactText.contains("조합확률")
            || compactText.contains("보관선수") || compactText.contains("추가효과")))
            || (compactText.contains("조합") && compactText.contains("보관선수")
                && compactText.contains("선호구단제외"));
        // Reset completion alert: the single centered confirmation must be handled
        // before generic reset, result, or loading logic.
        boolean resetComplete=(compactText.contains("계정정보") || compactText.contains("라인업및모든"))
            && (compactText.contains("초기화되었습니다") || compactText.contains("초기화됐습니다")
                || compactText.contains("초기화되었") || compactText.contains("초기화완료"));
        if(resetComplete) {
            // The next account cycle must accept the team selection again.
            restartPending=true; teamTapped=false; clubConfirmed=false;
            stage=0; lastResult=-1; repeatResult=0; sameScreen=0; previous="";
            for(Text.Line line:lines) {
                Rect box=line.getBoundingBox();
                if(box!=null && line.getText().replaceAll("\\s+","").equals("확인")
                    && Math.abs(box.centerX()-w*.5f)<h*.18f
                    && box.centerY()>h*.54f && box.centerY()<h*.72f)
                    return new Decision("초기화 완료 알림 확인",box,false,false,false);
            }
            return gamePoint("초기화 완료 알림 확인",w,h,.50f,.628f);
        }
        long now=android.os.SystemClock.elapsedRealtime();
        // One protection attempt per account cycle. The middle tile is the Impact ticket.
        if(compactText.contains("보호아이템선택")) {
            if(impactProtectionFinished)
                return gamePoint("이미 처리한 보호권 창 닫기",w,h,.728f,.226f);
            if(impactProtectionConfirmSent) {
                if(now-protectionActionAt<3000)return wait("임팩트 보호권 확인 반영 대기");
                impactProtectionFinished=true;impactProtectionConfirmSent=false;
                return gamePoint("보호권 창 응답 없음 · 닫고 조합 계속",w,h,.728f,.226f);
            }
            if(!protectionTicketChosen) {
                if(impactProtectionUnavailable(image,lines,w,h)) {
                    impactProtectionFinished=true;
                    return gamePoint("임팩트 보호권 0장 · 무료 횟수 없음 · 닫기",w,h,.728f,.226f);
                }
                protectionTicketChosen=true;protectionActionAt=now;
                return gamePoint("가운데 임팩트 등급 보호권 선택",w,h,.50f,.321f);
            }
            if(now-protectionActionAt<400)return wait("보호권 선택 반영 대기");
            impactProtectionConfirmSent=true;protectionActionAt=now;
            return gamePoint("임팩트 보호권 확인",w,h,.50f,.760f);
        }
        if(comboScreen && impactProtectionConfirmSent) {
            impactProtectionFinished=true;
            impactProtectionConfirmSent=false;
        }
        // Combination tutorial/guide closes before any switch, card or generic confirmation.
        // The guide may hide the normal combination labels; its header or known flow is enough.
        boolean comboGuideContext=comboScreen || headerText(lines,w,h,"조합")
            || (swapDone && !comboStarted && !comboAwaitingResult && compactText.contains("조합"));
        if(comboGuideContext && !comboAwaitingResult && stage!=10) {
            Rect guideX=comboGuideClose(image,lines,w,h);
            if(guideX!=null) {
                comboReadyAt=-1;
                if(comboHelpLastTapAt>=0 && now-comboHelpLastTapAt<800)
                    return wait("조합 안내 X 닫힘 확인 중");
                comboHelpLastTapAt=now;
                return new Decision("조합 안내 X 닫기",guideX,false,false,false);
            }
        }
        // The replacement title must actually be in the top header, not in a log or a tab.
        boolean replacementScreen=headerText(lines,w,h,"선수교체")
            || (compactText.contains("교체할선수") && compactText.contains("세트덱스코어"));
        boolean lineupScreen=!replacementScreen && (headerText(lines,w,h,"라인업")
            || (compactText.contains("라인업") && compactText.contains("타자") && compactText.contains("투수")));
        if(lineupScreen) {
            Rect helpX=findHeaderCross(image,w,h,.958f,.045f);
            if(helpX!=null) return new Decision("라인업 설명 X 닫기",helpX,false,false,false);
        }
        // The three blue action buttons are visible even if OCR misses their labels.
        // Prioritize the rightmost Replace button over any reserve or card tap.
        // The header can temporarily become a news ticker. Do not require "라인업" OCR
        // once the selected-player action panel is actually present.
        Rect lineupReplace=replaceButton(lines,w,h,true);
        boolean panelLabels=compactText.contains("상세정보") && compactText.contains("선수관리");
        boolean lineupTabVisible=activeBatterTab(image,w,h)||activePitcherTab(image,w,h);
        if(!replacementScreen && !comboScreen && !(reserveCardChosen && lineupCardBefore!=null)
            && !pitcherTabPending && lineupSwapStep!=5 && lineupSwapStep!=6 &&
            ((lineupReplace!=null && panelLabels) ||
             (lineupActionPanel(image,w,h) && (lineupScreen || lineupTabVisible || panelLabels)))) {
            if(activePitcherTab(image,w,h)) lineupSwapStep=4;
            else if(activeBatterTab(image,w,h)) lineupSwapStep=1;
            reserveTapSent=false;reserveCardChosen=false;reservePreviewBefore=null;
            if(lineupReplaceTapAt>=0 && now-lineupReplaceTapAt<900)
                return wait("선수 교체 화면 전환 대기");
            lineupReplaceTapAt=now;
            return lineupReplace!=null ? new Decision("선택 선수 · 교체 버튼",lineupReplace,false,false,false)
                : gamePoint("선택 선수 · 우측 교체 버튼",w,h,.853f,.903f);
        }
        if(compactText.contains("변경사항을저장")) {
            if(lineupSwapStep==5)lineupSwapStep=6;
            return gamePoint("라인업 변경 사항 저장 확인",w,h,.60f,.627f);
        }
        if (replacementScreen
            && !compactText.contains("교체하시겠습니까") && !compactText.contains("교체를진행")) {
            long t=android.os.SystemClock.elapsedRealtime();
            lineupReplaceTapAt=-1;
            int[] preview=swapFingerprint(image,w,h,.697f,.17f,.045f,.075f);
            // Detect an occupied right-side preview directly, including a user-selected
            // card and grayscale portraits. A color-only fingerprint can miss those.
            boolean chosen=selectedReplacementPreview(image,lines,w,h);
            if(chosen) {
                if(reserveCardChosen && t-replacementActionAt<1000)
                    return wait("교체 화면 전환 대기");
                if(reserveTapSent && !reserveCardChosen && t-replacementActionAt<220)
                    return wait("선수 선택 반영 대기");
                reserveCardChosen=true;replacementActionAt=t;
                Rect replace=replaceButton(lines,w,h,false);
                return replace!=null ? new Decision("선택 반영 · 교체 버튼",replace,false,false,false)
                    : gamePoint("선택 반영 · 하단 교체 버튼",w,h,.50f,.906f);
            }
            if(reserveCardChosen) {
                if(t-replacementActionAt<1500) return wait("교체 후 화면 전환 대기");
                reserveCardChosen=false;reserveTapSent=false;
            }
            if(reserveTapSent && t-replacementActionAt<1300)return wait("보관 카드 터치 반영 대기");
            for(int col=0;col<9;col++) {
                float gx=.054f+col*.111f;
                int cx=gameX(w,h,gx),cy=Math.round(h*.624f);
                if(!replacementTilePresent(image,w,h,gx))continue;
                if(comboTileGrade(image,lines,w,h,cx,cy)!=0)continue;
                reservePreviewBefore=preview;
                reserveTapSent=true;
                replacementActionAt=t;
                return gamePoint("보관 선수 카드 실제 터치",w,h,gx,.624f);
            }
            return wait("교체 가능한 보관 선수 재탐색");
        }
        if (s.contains("교체하시겠습니까") || s.contains("교체를 진행")) {
            return tapAt(lines,"확인","선수 교체 확인",w,h,.61f,.74f);
        }
        if (lineupScreen && !compactText.contains("퀵메뉴")) {
            if(pitcherTabPending && !activePitcherTab(image,w,h)) {
                if(now-lineupCardTapAt<1200)return wait("투수 탭 전환 확인");
                lineupCardTapAt=now;
                return gamePoint("타자 교체 후 투수 탭 이동",w,h,.375f,.086f);
            }
            if(pitcherTabPending && activePitcherTab(image,w,h)) {
                pitcherTabPending=false;lineupSwapStep=4;
            }
            if(compactText.contains("변경사항을저장"))
                return gamePoint("라인업 저장 확인",w,h,.60f,.627f);
            boolean pitcher=activePitcherTab(image,w,h);
            boolean batter=activeBatterTab(image,w,h);
            if(pitcher==batter) {
                if(lineupSwapStep==5 || lineupSwapStep==6)
                    return gamePoint("투수 교체 후 구단 관리 이동",w,h,.90f,.965f);
                return wait("현재 라인업 탭 재확인");
            }
            float gx=pitcher?.695f:.568f,gy=pitcher?.465f:.36f;
            String wanted=pitcher?LINEUP_PITCHER:LINEUP_IMPACT;
            // After a replacement, verify the actual lineup card changed before
            // classifying it again. The thumbnail may have no readable year.
            if(reserveCardChosen && lineupCardBefore!=null) {
                int[] current=swapFingerprint(image,w,h,gx,gy,.035f,.045f);
                if(swapDifference(lineupCardBefore,current)>=12) {
                    if(++swapStableFrames<2)return wait("교체된 라인업 카드 재확인");
                    reserveCardChosen=false;reserveTapSent=false;
                    reservePreviewBefore=null;lineupCardBefore=null;swapStableFrames=0;
                    if(!pitcher) {
                        lineupSwapStep=3;pitcherTabPending=true;lineupCardTapAt=now;
                        return gamePoint("타자 교체 완료 · 투수 탭으로 이동",w,h,.375f,.086f);
                    }
                    lineupSwapStep=5;pitcherTabPending=false;
                    return gamePoint("투수 교체 완료 · 구단 관리",w,h,.90f,.965f);
                }
                if(android.os.SystemClock.elapsedRealtime()-replacementActionAt<3000)
                    return wait("교체 결과 반영 대기");
                reserveCardChosen=false;reserveTapSent=false;lineupCardBefore=null;
            }
            int starterGrade=comboTileGrade(image,lines,w,h,gameX(w,h,gx),Math.round(h*gy));
            if(starterGrade<0) return wait("라인업 임팩트 여부 재판독");
            boolean impact=starterGrade==1;
            // Resuming automation mid-lineup must recover from the actual active tab.
            if(!impact) {
                boolean occupied=replacementLineupTilePresent(image,w,h,gx,gy);
                if(!occupied)return wait("라인업 카드 표시 재확인");
                if(++swapStableFrames<2)return wait("일반 선수 교체 상태 재확인");
                reserveCardChosen=false;reserveTapSent=false;reservePreviewBefore=null;
                lineupCardBefore=null;swapStableFrames=0;
                if(!pitcher) {
                    lineupSwapStep=3;pitcherTabPending=true;lineupCardTapAt=now;
                    return gamePoint("타자 교체 완료 · 투수 탭으로 이동",w,h,.375f,.086f);
                }
                lineupSwapStep=5;pitcherTabPending=false;
                return gamePoint("투수 교체 완료 · 구단 관리",w,h,.90f,.965f);
            }
            swapStableFrames=0;pitcherTabPending=false;
            lineupSwapStep=pitcher?4:1;
            if(compactText.contains("상세정보") && compactText.contains("선수관리") && compactText.contains("교체"))
                return gamePoint("임팩트 선수 교체 메뉴 열기",w,h,.853f,.903f);
            if(now-lineupCardTapAt<1500)return wait("선수 카드 메뉴 전환 대기");
            lineupCardTapAt=now;
            lineupCardBefore=swapFingerprint(image,w,h,gx,gy,.035f,.045f);
            return gamePoint(wanted+" 임팩트 카드 중앙 터치",w,h,gx,gy);
        }
        if(compactText.contains("새로운출석시작") && attendanceAlertTitle(lines,w,h)) {
            Rect confirm=attendancePopupConfirm(lines,w,h);
            long t=android.os.SystemClock.elapsedRealtime();
            if(t-attendanceRewardAt<1400) return wait("새로운 출석 알림 전환 대기");
            attendanceRewardAt=t;
            if(confirm!=null)return new Decision("새로운 출석 시작 확인",confirm,false,false,false);
            return gamePoint("새로운 출석 시작 확인 위치",w,h,.50f,.628f);
        }
        // A reward dialog can retain the attendance calendar text behind it.
        // Prioritize the actual confirmation button over selecting day one again.
        if(!comboScreen && !lineupScreen && !replacementScreen && stage!=10
            && !premiumScoutEntered && !scoutDone && !attendanceSkipped) {
            boolean attendanceContext=attendanceRewardOpened ||
                compactText.contains("출석체크") || compactText.contains("출석보상");
            if(attendanceContext) {
                Rect confirmation=attendancePopupConfirm(lines,w,h);
                boolean rewardText=compactText.contains("획득하셨습니다") || compactText.contains("획득했습니다")
                    || compactText.contains("보상을받았습니다") || compactText.contains("수령했습니다")
                    || compactText.contains("이미수령") || compactText.contains("이미획득");
                if(confirmation!=null && rewardText) {
                    attendanceClaimed=true;
                    return new Decision("출석 보상 수령 후 확인 버튼",confirmation,false,false,false);
                }
                if(rewardText && (compactText.contains("획득했습니다") || compactText.contains("획득하셨습니다")
                    || compactText.contains("보상을받았습니다") || compactText.contains("수령했습니다")
                    || compactText.contains("수령하였습니다"))) {
                    attendanceClaimed=true;
                    return gamePoint("출석 보상 수령 후 확인 위치",w,h,.50f,.604f);
                }
            }
        }
        if((compactText.contains("선택한카드변경") || compactText.contains("변경을원할시"))
            && compactText.contains("선택하기"))
            return gamePoint("스카우트 카드 선택하기",w,h,.50f,.936f);
        if(compactText.contains("원하는카드를선택")) {
            long t=android.os.SystemClock.elapsedRealtime();
            if(scoutRevealCardChosen && t-revealTapAt<1600) return wait("선택한 카드 화면 전환 대기");
            scoutRevealCardChosen=true; revealTapAt=t;
            return gamePoint("스카우트 카드 한 장 선택",w,h,.303f,.465f);
        }
        // These two dialogs have image buttons. OCR can see the dialog text while
        // missing the blue button, so use its measured position in the game viewport.
        if(compactText.contains("튜토리얼스킵") && compactText.contains("튜토리얼을스킵합니다"))
            return point("튜토리얼 건너뛰기 확인",w,h,.554f,.627f);
        if(compactText.contains("감독을시작하시겠습니까"))
            return point("구단·주력 선수 확인",w,h,.556f,.719f);
        if (s.contains("networking") || s.contains("loading") || s.contains("로딩") || s.contains("네트워크"))
            return wait("네트워크/로딩 대기");
        String label = s.replaceAll("[0-9\\s]", "");
        if (label.equals(previous)) sameScreen++; else { previous=label; sameScreen=0; unknownFrames=0; }
        if (sameScreen > 25) { sameScreen=0; return wait("같은 화면 재확인 중"); }
        // The result card is the large card in the upper middle of the reveal screen.
        if (!comboScreen && !lineupScreen && !replacementScreen && s.contains("공유하기") && s.contains("확인")) {
            String resultText=cardRegionText(lines,w,h);
            matchedNamedTarget=matchesTarget(resultText);
            int ovr = resultOvr(lines, w, h);
            if (ovr < 0) return wait("앞면 카드 OVR 표시 대기");
            if (ovr == lastResult) repeatResult++; else { lastResult=ovr; repeatResult=1; }
            if (repeatResult < 2) return wait("결과 카드 OVR 재확인 " + ovr);
            if (isGoodTarget(resultText,ovr)) return stop("목표 임팩트 확인 OVR " + ovr + " · 리세마라 중지 · 계정 보존");
            Rect resultX=closeMark(image,lines,w,h);
            if(comboAwaitingResult) {
                if(resultX==null) resultX=comboGuideClose(image,lines,w,h);
                comboCount++; comboAwaitingResult=false; comboStarted=false;
                comboMissingImpactFrames=0;
                protectionTicketChosen=false; protectionSlotOpened=false;
                teamExclusionTapPending=false;
                comboExpected=0; comboPositions.clear();
                if(resultX!=null) return new Decision("평범한 임팩트 결과 닫기 X",resultX,false,false,false);
                return tapAt(lines,"확인","평범한 임팩트 결과 닫고 다음 조합",w,h,.61f,.74f);
            }
            if (!comboAwaitingResult && (scoutTenDone || scoutFreeDone>0)) scoutRevealCardChosen=false;
            if(resultX!=null) return new Decision("결과 화면 닫기 X",resultX,false,false,false);
            if (!comboAwaitingResult && (scoutTenDone || scoutFreeDone>0))
                return tapAt(lines,"확인","스카우트 결과 닫기",w,h,.61f,.74f);
            stage=10; teamTapped=false;
            return tap(lines, "확인", "OVR " + ovr + " · 결과 확인", w,h);
        }
        // Only explicit reset dialogs can stop for a missing reset authorization.
        // Settings/menu words alone are not an account-reset confirmation.
        if (!comboScreen) {
            boolean resetEntry=compactText.contains("com2usprobaseball") && compactText.contains("초기화");
            boolean resetWarning=compactText.contains("정말초기화")
                || (compactText.contains("계정초기화") && compactText.contains("초기화진행") && compactText.contains("구매"));
            if(resetEntry || resetWarning) {
                if(stage<10)return stop("초기화 전 결과 판정 기록 없음");
                boolean filled=false;
                if(resetEntry) for(Text.Line line:lines) {
                    Rect box=line.getBoundingBox();
                    if(box!=null && box.centerY()>h*.45f && box.centerY()<h*.50f
                        && line.getText().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]","").contains("COM2USPROBASEBALL"))
                        filled=true;
                }
                if(resetEntry && !filled) {
                    // Service focuses the gray field and enters the required phrase.
                    return new Decision("초기화 입력칸 · COM2US PROBASEBALL 입력",null,false,false,true);
                }
                Rect confirm=resetConfirm(lines,w,h);
                return confirm!=null ? new Decision("초기화 확인",confirm,false,false,false)
                    : gamePoint("초기화 확인 버튼",w,h,.605f,.655f);
            }
            if(stage==10 && s.contains("google") && s.contains("hive")
                && (compactText.contains("게임초기화") || compactText.contains("계정초기화")))
                return gamePoint("계정 탭 · 게임 초기화",w,h,.415f,.737f);
            if(stage==10 && compactText.contains("게임설정") && !compactText.contains("퀵메뉴")) {
                if(compactText.contains("사운드") || compactText.contains("그래픽"))
                    return gamePoint("게임 설정 · 계정 탭",w,h,.716f,.16f);
                if(compactText.contains("도감") || compactText.contains("포지션특훈"))
                    return gamePoint("구단 관리 · 게임 설정",w,h,.865f,.875f);
            }

        }
        if(restartPending && !resetComplete && !compactText.contains("초기화")) {
            if(compactText.contains("터치하여시작") || compactText.contains("터치해서시작")
                || compactText.contains("tap to start".replace(" ",""))
                || compactText.contains("게임시작")) {
                long t=android.os.SystemClock.elapsedRealtime();
                if(t-restartTapAt<1200)return wait("게임 시작 화면 전환 대기");
                restartTapAt=t;
                return gamePoint("초기화 후 게임 시작",w,h,.50f,.80f);
            }
            if(compactText.contains("구단주가될팀을고르세요") || s.contains("team select")
                || (s.contains("두산 베어스") && s.contains("선수 라인업")))
                restartPending=false;
        }
        if (s.contains("team select") || s.contains("구단주가 될 팀을 고르세요")
            || (s.contains("두산 베어스") && s.contains("선수 라인업"))) {
            if(teamTapped && now-selectionTapAt<1600) return wait("구단 선택 화면 전환 대기");
            stage=0;
            scoutDone=false; swapDone=false; comboPositions.clear(); comboExpected=0;
            clubConfirmed=false; starterCardChosen=false; impactCardChosen=false;
            batterCardChosen=false; pitcherCardChosen=false; playerDetailSelected=false;
            reserveCardChosen=false; reserveTapSent=false; reservePreviewBefore=null; lineupCardBefore=null;
            swapStableFrames=0; replacementActionAt=0; pitcherTabPending=false;
            scoutTenDone=false; scoutFreeDone=0; scoutScrollCount=0; scoutRevealCardChosen=false; scoutAnimationAt=-1;
            comboCount=0; comboAwaitingResult=false; protectionDeselected=false; comboStarted=false;
            comboMissingImpactFrames=0;
            comboUncertainImpactSeen=false;
            teamExclusionVerified=false; teamExclusionTapPending=false;
            comboHelpLastTapAt=-1; comboReadyAt=-1; exclusionTapAt=-1;
            protectionTicketChosen=false;
            impactProtectionFinished=false; impactProtectionConfirmSent=false;
            protectionActionAt=0; comboActionAt=0; lineupCardTapAt=0; lineupReplaceTapAt=-1;
            protectionSlotOpened=false;
            lineupSwapStep=0;
            attendanceSkipped=false; attendanceClaimed=false; attendanceRewardOpened=false; attendanceCloseAttempts=0;
            attendanceOpenAttempts=0; attendanceOpenAt=0; attendanceRewardAt=0;
            premiumScoutEntered=false; premiumScoutBottomReached=false;
            teamTapped=true; selectionTapAt=now;
            Decision select=tap(lines,"선택","구단 선택 확인",w,h);
            return select.stop ? point("구단 선택 확인",w,h,.62f,.875f) : select;
        }
        if ((s.contains("선수 라인업") && (s.contains("선택 구단") || s.contains("두산")))
            || s.contains("구단주가 될 팀을 고르세요")) {
            if (!clubConfirmed || now-selectionTapAt>=1600) {
                clubConfirmed=true; selectionTapAt=now;
                return tap(lines,"선택","구단 선택 완료",w,h);
            }
            return wait("구단 선택 후 화면 전환 대기");
        }
        if (s.contains("주력 타자") && (s.contains("한 명") || s.contains("선택"))) {
            if (!batterCardChosen || now-selectionTapAt>=1600) {
                Rect candidate=playerNamed(lines,w,h,LINEUP_IMPACT);
                if(candidate==null) return wait(LINEUP_IMPACT+" 주력 타자 카드 찾는 중");
                batterCardChosen=true; selectionTapAt=now;
                return new Decision("주력 타자 오명진 선택",candidate,false,false,false);
            }
            return wait("주력 타자 카드 화면 전환 대기");
        }
        if (s.contains("주력 투수") && (s.contains("한 명") || s.contains("선택"))) {
            // The batter's detail page has already been accepted before the pitcher prompt.
            playerDetailSelected=false;
            if (!pitcherCardChosen || now-selectionTapAt>=1600) {
                Rect candidate=playerNamed(lines,w,h,LINEUP_PITCHER);
                if(candidate==null) return wait(LINEUP_PITCHER+" 주력 투수 카드 찾는 중");
                pitcherCardChosen=true; selectionTapAt=now;
                return new Decision("주력 투수 김택연 선택",candidate,false,false,false);
            }
            return wait("주력 투수 카드 화면 전환 대기");
        }
        if (s.contains("감독을 시작하시겠습니까") ||
            (s.contains("선택 구단") && s.contains("주력 타자") && s.contains("주력 투수"))) {
            clubConfirmed=true;
            return point("구단·주력 선수 확인",w,h,.556f,.719f);
        }
        if (!replacementScreen && !lineupScreen && !compactText.contains("교체할선수") && (s.contains("선수정보") || (s.contains("파워") && s.contains("정확") && s.contains("선택")))) {
            if (!playerDetailSelected || now-selectionTapAt>=1600) {
                playerDetailSelected=true; selectionTapAt=now;
                return tapAt(lines,"선택","선수 카드 선택",w,h,.62f,.96f);
            }
            return wait("선수 선택 후 다음 단계 대기");
        }
        if (s.contains("튜토리얼") && s.contains("스킵") && stage < 10) {
            introductionSkipped=true;
            return point("튜토리얼 건너뛰기 확인",w,h,.554f,.627f);
        }
        if (s.contains("스킵") && stage < 10) {
            introductionSkipped=true;
            return tap(lines,"스킵","튜토리얼 건너뛰기",w,h);
        }
        String compact=s.replace(" ","");
        if(compact.contains("출석보상") && (compact.contains("획득하셨습니다") || compact.contains("획득했습니다")
            || compact.contains("이미획득") || compact.contains("이미수령"))) {
            attendanceClaimed=true;
            return point("출석 보상 획득 확인",w,h,.50f,.604f);
        }
        if (attendanceCalendar(lines,w,h)) {
            if(firstAttendanceClaimed(image,w,h)) attendanceClaimed=true;
            if(!attendanceClaimed) {
                Rect receive=attendanceReceiveButton(lines,w,h);
                long t=android.os.SystemClock.elapsedRealtime();
                if(receive!=null) {
                    if(attendanceRewardOpened && t-attendanceRewardAt<1800)
                        return wait("출석 보상 수령 반영 대기");
                    attendanceRewardOpened=true; attendanceRewardAt=t;
                    return new Decision("출석 보상 받기",receive,false,false,false);
                }
                if(attendanceRewardOpened && t-attendanceRewardAt<1800)
                    return wait("출석 보상 팝업 대기");
                if(attendanceCloseAttempts>=2 && t-attendanceRewardAt>=3000) attendanceCloseAttempts=0;
                if(attendanceCloseAttempts<2) {
                    attendanceCloseAttempts++; attendanceRewardOpened=true; attendanceRewardAt=t;
                    return gamePoint("신규 출석 첫날 보상 확인",w,h,.303f,.342f);
                }
                return wait("출석 수령 여부 재확인");
            }
            attendanceSkipped=true;
            Rect attendanceX=closeMark(image,lines,w,h);
            if(attendanceX!=null) return new Decision("출석 보상 완료 후 닫기",attendanceX,false,false,false);
            return gamePoint("출석 완료 화면 닫기",w,h,.50f,.935f);
        }
        if (s.contains("티켓") && (s.contains("보상") || s.contains("받기") || s.contains("획득")))
            return tapFirst(lines,new String[]{"모두 받기","받기","확인"},"티켓 보상 받기",w,h);
        if (s.contains("티켓 사용") || (s.contains("티켓") && s.contains("선수 뽑기")))
            return tapFirst(lines,new String[]{"티켓 사용","사용","영입","뽑기","스카우트"},"티켓 선수 뽑기",w,h);
        if (s.contains("선수 선택") && (s.contains("임팩트") || s.contains("보관함"))) {
            if (!impactCardChosen) {
                Rect candidate=firstPlayerCard(lines,w,h);
                impactCardChosen=true;
                return candidate==null ? point("임팩트 카드 선택",w,h,.50f,.55f)
                    : new Decision("임팩트 카드 선택",candidate,false,false,false);
            }
            return tap(lines,"선택","임팩트 카드 선택 확인",w,h);
        }
        if (compactText.contains("변경사항을저장")) {
            // Save dialog: reference (851,578). Batter save must not end pitcher work.
            if(lineupSwapStep==5) lineupSwapStep=6;
            return gamePoint("라인업 변경 사항 저장 확인",w,h,.60f,.627f);
        }
        // Generic confirmation: exact OCR button label, never a sentence containing 확인.
        // Result and destructive-reset guards above retain priority.
        if(!compactText.contains("초기화") && !compactText.contains("조합확률")
            && !compactText.contains("공유하기") && !compactText.contains("보호아이템선택")
            && !comboScreen && !comboAwaitingResult && !hasResultCard(lines,w,h)) {
            Rect confirm=null;
            for(Text.Line line:lines) {
                Rect b=line.getBoundingBox();
                if(b!=null && b.centerY()>h*.35f && b.centerX()>gameX(w,h,.10f)
                    && b.centerX()<gameX(w,h,.95f) && line.getText().replaceAll("\\s+","").equals("확인"))
                    confirm=b;
            }
            if(confirm!=null) return new Decision("확인 버튼 자동 터치",confirm,false,false,false);
        }
        if (compactText.contains("상세정보") && compactText.contains("선수관리") && compactText.contains("교체")
            && (lineupSwapStep==1 || lineupSwapStep==4)) {
            return gamePoint("선택한 임팩트 선수 교체 열기",w,h,.853f,.903f);
        }
        if (s.contains("구매") && s.contains("확인")) {
            if(scoutAnimationAt>=0) scoutAnimationAt=android.os.SystemClock.elapsedRealtime();
            return tapAt(lines,"확인","스카우트 구매 확인",w,h,.61f,.74f);
        }
        if ((lineupSwapStep==5 || lineupSwapStep==6) && compactText.contains("구단관리")
            && compactText.contains("조합") && !compactText.contains("퀵메뉴")) {
            swapDone=true; lineupSwapStep=7;
            return gamePoint("구단 관리 · 조합 열기",w,h,.824f,.78f);
        }
        if (comboScreen) {
            if(stage==10) return tap(lines,"뒤로가기","초기화 메뉴로 이동",w,h);
            if(!teamExclusionVerified) {
                // Start the one-second timer only after the normal combination screen is visible.
                if(comboReadyAt<0) comboReadyAt=now;
                if(now-comboReadyAt<1000) return wait("조합 안내 닫힌 뒤 1초 대기");
                // Fixed switch bounds from reference: x478..514, y528..550.
                Rect toggle=new Rect(gameX(w,h,.150f),Math.round(h*.572f),
                    gameX(w,h,.195f),Math.round(h*.597f));
                int state=teamExclusionSwitchState(image,toggle);
                if(state==0) {
                    teamExclusionVerified=true;
                    teamExclusionTapPending=false;
                } else if(exclusionTapAt>=0) {
                    // Never send a second touch, even on stale OCR or a delayed response.
                    if(now-exclusionTapAt<3000) return wait("선호 구단 제외 OFF 반영 확인 중");
                    return wait("선호 구단 제외 OFF 미확인 · 재터치 금지 · 수동 OFF 확인 대기");
                } else if(state==1) {
                    exclusionTapAt=now;teamExclusionTapPending=true;
                    return gamePoint("선호 구단 제외 OFF 1회",w,h,.172f,.584f);
                } else {
                    return wait("선호 구단 제외 스위치 상태 재확인");
                }
            }
            comboStarted=true;
            int selected=selectedComboCards(image,lines,w,h);
            if(comboAwaitingResult) {
                if(now-comboActionAt<12000)return wait("조합 결과 전환 대기");
                return stop("조합 결과 미확인 · 중복 조합 방지를 위해 중지");
            }
            if(selected<comboExpected) {
                if(now-comboActionAt<3000)return wait("조합 선택 반영 대기");
                comboExpected=selected;comboPositions.clear();
            }
            if(selected>=3 && !impactProtectionFinished && !protectionSlotOpened) {
                protectionSlotOpened=true;protectionActionAt=now;
                return gamePoint("추가 효과 보호권 슬롯 열기",w,h,.698f,.460f);
            }
            if(selected>=3 && !impactProtectionFinished) {
                if(now-protectionActionAt<3000)return wait("임팩트 보호권 처리 대기");
                impactProtectionFinished=true; // Never reopen the shield in this cycle.
            }
            if(selected>=3) {
                comboExpected=0;comboPositions.clear();
                comboAwaitingResult=true;comboActionAt=now;
                Rect action=comboActionButton(image,lines,w,h);
                if(action==null) {
                    comboAwaitingResult=false;
                    return wait("조합하기 버튼 위치 확인");
                }
                return new Decision("일반 카드 2장 + 임팩트 카드 1장 조합",action,false,false,false);
            }
            // User requested visible inventory only: never scroll or rewind.
            // nextComboCard ranks ordinary 1–3, then 4, then 5 stars in one pass.
            comboUncertainImpactSeen=false;
            Rect card=nextComboCard(image,lines,w,h,selected,5);
            if(card==null) {
                if(++comboMissingImpactFrames<3)
                    return wait("현재 보관 선수 화면 재확인 "+comboMissingImpactFrames+"/3");
                // No target was obtained in the completed combination cycle.
                stage=10;comboStarted=false;comboExpected=0;comboPositions.clear();
                comboMissingImpactFrames=0;
                return tapAt(lines,"뒤로가기",selected<2
                    ?"현재 화면 일반 카드 1장 이하 · 초기화"
                    :"현재 화면 임팩트 없음 · 초기화",w,h,.50f,.98f);
            }
            comboMissingImpactFrames=0;
            comboExpected=selected+1;comboActionAt=now;
            comboPositions.add(cardPosition(card,w,h));
            return new Decision((selected<2?"일반 카드 선택 ":"임팩트 카드 선택 ")+comboExpected+"/3",card,false,false,false);
        }
        if (!comboScreen && !lineupScreen && !replacementScreen && !s.contains("스카우트") && !s.contains("조합 확률")
            && (compactText.contains("공유하기") || exactLabel(lines,"확인"))
            && !compactText.contains("선택한카드변경") && hasResultCard(lines,w,h)) {
            String cardText=cardRegionText(lines,w,h);
            matchedNamedTarget=matchesTarget(cardText);
            int ovr=resultOvr(lines,w,h);
            if(ovr<0) return wait("결과 선수 OVR 판독 재시도");
            if(isGoodTarget(cardText,ovr)) {
                return stop("좋은 임팩트 확인 · 리세마라 중지");
            }
            Rect resultX=closeMark(image,lines,w,h);
            if(comboAwaitingResult) {
                if(resultX==null) resultX=comboGuideClose(image,lines,w,h);
                comboCount++; comboAwaitingResult=false; comboStarted=false;
                comboMissingImpactFrames=0;
                protectionTicketChosen=false; protectionSlotOpened=false;
                teamExclusionTapPending=false;
                comboExpected=0; comboPositions.clear();
                if(resultX!=null) return new Decision("평범한 임팩트 결과 닫기 X",resultX,false,false,false);
                return tapAt(lines,"확인","평범한 임팩트 결과 닫고 다음 조합",w,h,.61f,.74f);
            }
            if(resultX!=null) return new Decision("결과 화면 닫기 X",resultX,false,false,false);
            if(!scoutDone && (scoutTenDone || scoutFreeDone>0))
                return tapAt(lines,"확인","스카우트 결과 확인",w,h,.61f,.74f);
            if(comboStarted || comboCount>0)
                return tapAt(lines,"확인","조합 결과 확인 후 다음 임팩트",w,h,.61f,.74f);
            if(ovr<76 || !matchedNamedTarget) {
                stage=10;
                return tap(lines,"확인","조건 미달 결과 확인 · 리세 재시작",w,h);
            }
        }
        // Quick navigation must outrank generic close and scout handlers.
        if (compactText.contains("퀵메뉴")) {
            if(stage==10) return tapFirst(lines,new String[]{"구단 관리","계정"},"구단 관리 · 계정 이동",w,h);
            if(scoutDone && !swapDone && lineupSwapStep>=5)
                return menuButton(lines,w,h,"구단관리","구단 관리 이동");
            if(scoutDone && !swapDone) return menuButton(lines,w,h,"라인업","라인업 교체 메뉴 열기");
            if(scoutDone && !comboStarted) return menuButton(lines,w,h,"조합","퀵 메뉴 · 조합 열기");
            if(scoutDone) return wait("스카우트 완료 · 홈 이동 금지");
            return tap(lines,"홈 메뉴","홈으로 이동",w,h);
        }
        if(scoutDone && (compactText.contains("프리미엄스카우트") || compactText.contains("선수스카우트")))
            return gamePoint("스카우트 완료 · 상단 퀵 메뉴",w,h,.56f,quickY(h));
        if(scoutDone && swapDone && !comboStarted && !comboScreen
            && compactText.contains("구단관리") && compactText.contains("조합")
            && compactText.contains("포지션")) {
            return gamePoint("구단 관리 · 조합 버튼 열기",w,h,.824f,.78f);
        }
        Rect close=closeMark(image,lines,w,h);
        if(close!=null) {
            return new Decision("닫기 X",close,false,false,false);
        }
        boolean premiumScoutText=s.replace(" ","").contains("프리미엄스카우트") || s.contains("premium scout");
        if(premiumScoutText && !premiumScoutEntered) {
            premiumScoutEntered=true;
            return tapAt(lines,"프리미엄 스카우트","프리미엄 스카우트 선택",w,h,.50f,.50f);
        }
        boolean scoutDrawControls=s.contains("10회") || s.contains("무료") || s.contains("뽑기");
        if(premiumScoutEntered && !premiumScoutBottomReached
            && (premiumScoutText || s.contains("스카우트") || s.contains("선수 뽑기") || scoutDrawControls)) {
            if(scoutScrollCount<3 || !s.replace(" ","").contains("고급스카우트")) {
                if(scoutScrollCount>=8) return stop("프리미엄 스카우트 화면 끝을 찾지 못함");
                scoutScrollCount++;
                return swipeUp(w,h,"프리미엄 스카우트 목록 끝으로 이동 "+scoutScrollCount);
            }
            premiumScoutBottomReached=true;
        }
        if (premiumScoutEntered && s.replace(" ","").contains("고급스카우트")) {
            if(!s.contains("고급 스카우트")) {
                if(!premiumScoutEntered && scoutScrollCount>=8) return stop("고급 스카우트 항목을 찾지 못함");
                if(!premiumScoutEntered) {
                scoutScrollCount++;
                return swipeUp(w,h,"고급 스카우트 찾는 중 "+scoutScrollCount);
                }
            }
            if(!scoutTenDone) {
                // Only the purple purchase button, never the 10-draw promotional caption.
                if(!purpleScoutButton(image,w,h,.50f,.81f)) return wait("고급 스카우트 10회 구매 버튼 위치 확인");
                scoutTenDone=true;
                scoutAnimationAt=android.os.SystemClock.elapsedRealtime();
                return gamePoint("고급 스카우트 10회 구매",w,h,.50f,.81f);
            }
            if(scoutFreeDone<2) {
                Rect free=null;
                for(Text.Line line:lines) {
                    Rect b=line.getBoundingBox();
                    if(b!=null && b.centerX()>gameX(w,h,.24f) && b.centerX()<gameX(w,h,.42f)
                        && b.centerY()>h*.70f && b.centerY()<h*.85f
                        && line.getText().replace(" ","").contains("무료") 
                        && purpleScoutButton(image,w,h,.33f,b.centerY()/(float)h)) free=b;
                }
                if(free!=null) {
                    scoutFreeDone++;
                    scoutAnimationAt=android.os.SystemClock.elapsedRealtime();
                    return new Decision("고급 스카우트 무료 "+scoutFreeDone+"/2",free,false,false,false);
                }
            }
            scoutDone=true;
            return gamePoint("스카우트 종료 · 상단 퀵 메뉴",w,h,.56f,quickY(h));
        }
        if (s.contains("확인") && s.contains("보상")) return tap(lines,"확인","보상 확인",w,h);
        if(stage==10 && compact.contains("게임설정")
            && (compact.contains("도감") || compact.contains("포지션특훈")))
            return gamePoint("구단 관리 · 게임 설정",w,h,.865f,.875f);
        if(stage==10 && compact.contains("구단관리")) {
            if(compact.contains("계정초기화")) return tap(lines,"계정 초기화","계정 초기화 열기",w,h);
            if(compact.contains("계정")) return tap(lines,"계정","구단 관리 · 계정",w,h);
            return tapAt(lines,"구단 관리","구단 관리 메뉴 펼치기",w,h,.50f,.035f);
        }
        if(s.contains("구단 관리") && s.contains("조합") && s.contains("포지션"))
            return gamePoint("구단 관리 · 조합 열기",w,h,.824f,.78f);
        if (scoutDone && !comboStarted && s.contains("스카우트"))
            return gamePoint("퀵 메뉴 역삼각형 열기",w,h,.56f,quickY(h));
        if (s.contains("스카우트") && (s.contains("커뮤니티") || s.contains("플레이 볼") || s.contains("홈 메뉴")
            || (attendanceSkipped && !s.contains("선수 스카우트") && !s.contains("고급 스카우트")
                && !s.contains("프리미엄 스카우트")))) {
            if(!attendanceClaimed && !attendanceSkipped) {
                long t=android.os.SystemClock.elapsedRealtime();
                if(attendanceOpenAttempts>0 && t-attendanceOpenAt<1800)
                    return wait("출석 화면 전환 대기");
                if(attendanceOpenAttempts<2) {
                    attendanceOpenAttempts++; attendanceOpenAt=t;
                    return gamePoint("출석 보상 확인 화면 열기",w,h,.959f,.26f);
                }
                attendanceSkipped=true;
            }
            return tap(lines,"스카우트","스카우트 메뉴 열기",w,h);
        }
        // Never guess a confirmation coordinate from non-button text.
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerY()>h*.35f && b.centerX()>gameX(w,h,.10f)
                && b.centerX()<gameX(w,h,.95f) && line.getText().replaceAll("\\s+","").equals("확인")
                && !compactText.contains("초기화") && !comboAwaitingResult)
                return new Decision("확인 버튼 자동 터치",b,false,false,false);
        }
        if (comboStarted && (s.contains("조합") || s.contains("보관 선수"))) {
            return tapAt(lines,"조합","임팩트 조합 화면 복귀",w,h,.80f,.95f);
        }
        if (s.contains("라인업") && s.contains("스카우트")) {
            if(stage==10) return gamePoint("초기화 메뉴 열기",w,h,.56f,quickY(h));
            if(scoutDone && !swapDone) return gamePoint("퀵 메뉴 역삼각형 · 라인업 교체",w,h,.56f,quickY(h));
            if(scoutDone && !comboStarted) return gamePoint("퀵 메뉴 역삼각형 · 임팩트 조합",w,h,.56f,quickY(h));
            if(!scoutDone) return tap(lines,"스카우트","스카우트 열기",w,h);
            if(!swapDone) return tap(lines,"라인업","라인업 열기",w,h);
            return tap(lines,"선수 관리","조합 메뉴 열기",w,h);
        }
        unknownFrames++;
        if (unknownFrames < 40) return wait("화면 전환/로딩 재확인 " + unknownFrames);
        unknownFrames=0;
        return wait("화면이 확인되지 않아 재탐색 중");
    }
    private Rect resetConfirm(List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerX()>gameX(w,h,.52f) && b.centerX()<gameX(w,h,.75f)
                && b.centerY()>h*.58f && b.centerY()<h*.72f
                && line.getText().replaceAll("\\s+","").equals("확인")) return b;
        }
        return null;
    }
    private boolean hasResultCard(List<Text.Line> lines,int w,int h) {
        int count=0;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerX()>gameX(w,h,.30f) && b.centerX()<gameX(w,h,.72f) && b.centerY()>h*.05 && b.centerY()<h*.62
                && OVR.matcher(line.getText()).find()) count++;
        }
        return count>=1;
    }
    private String cardRegionText(List<Text.Line> lines,int w,int h) {
        StringBuilder out=new StringBuilder();
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerX()>gameX(w,h,.28f) && b.centerX()<gameX(w,h,.74f) && b.centerY()>h*.04 && b.centerY()<h*.70)
                out.append(line.getText()).append(' ');
        }
        return out.toString().replace(" ","").toLowerCase(Locale.ROOT);
    }
    private boolean matchesTarget(String text) {
        for(String[] target:TARGETS)
            if(text.contains(target[0].toLowerCase(Locale.ROOT)) && text.contains(target[1].toLowerCase(Locale.ROOT))) return true;
        return false;
    }
    private boolean isGoodTarget(String text,int ovr) {
        for(String[] target:TARGETS) {
            if(text.contains(target[0].toLowerCase(Locale.ROOT))
                && text.contains(target[1].toLowerCase(Locale.ROOT)))
                return ovr >= (target[0].equals("오승환") && target[1].equals("여름사나이") ? 75 : 76);
        }
        return false;
    }
    private int resultOvr(List<Text.Line> lines,int w,int h) {
        int best=-1; int size=0;
        for (Text.Line line : lines) {
            Rect b=line.getBoundingBox(); if (b==null) continue;
            if (b.centerX()<gameX(w,h,.34f) || b.centerX()>gameX(w,h,.65f) || b.centerY()<h*.08 || b.centerY()>h*.42) continue;
            Matcher m=OVR.matcher(line.getText());
            if (m.find() && b.height()>size) { size=b.height(); best=Integer.parseInt(m.group(1)); }
        }
        return best;
    }
    private Decision tap(List<Text.Line> lines,String keyword,String message,int w,int h) {
        for (int i=lines.size()-1;i>=0;i--) {
            Text.Line line=lines.get(i); Rect b=line.getBoundingBox();
            String normalized=line.getText().replace(" ","").replace("|", "l");
            if (b!=null && normalized.contains(keyword.replace(" ","")))
                return new Decision(message,b,false,false,false);
        }
        // Korean game buttons are often rendered as images and omitted by OCR. These
        // fallbacks are only reached inside a screen-specific rule above.
        if (keyword.equals("확인") || keyword.equals("선택") || keyword.equals("받기")
            || keyword.equals("모두 받기") || keyword.equals("티켓 사용") || keyword.equals("사용")
            || keyword.equals("영입") || keyword.equals("뽑기"))
            return point(message+" · 버튼 위치 보정",w,h,.50f,.96f);
        return stop(keyword+" 버튼을 찾지 못함");
    }
    private Decision tapAt(List<Text.Line> lines,String keyword,String message,int w,int h,float x,float y) {
        for(int i=lines.size()-1;i>=0;i--) {
            Text.Line line=lines.get(i); Rect b=line.getBoundingBox();
            if(b!=null && line.getText().replace(" ","").contains(keyword.replace(" ","")))
                return new Decision(message,b,false,false,false);
        }
        return point(message+" · 화면 위치 보정",w,h,x,y);
    }
    private Decision tapFirst(List<Text.Line> lines,String[] keywords,String message,int w,int h) {
        for(int i=lines.size()-1;i>=0;i--) {
            Text.Line line=lines.get(i); Rect b=line.getBoundingBox();
            if(b==null) continue;
            String normalized=line.getText().replace(" ","").replace("|", "l");
            for(String key:keywords) if(normalized.contains(key.replace(" ","")))
                return new Decision(message,b,false,false,false);
        }
        return point(message+" · 버튼 위치 보정",w,h,.50f,.885f);
    }
    private Rect firstPlayerCard(List<Text.Line> lines,int w,int h) {
        Rect best=null; int bestY=-1;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerY()<h*.28 || b.centerY()>h*.78
                || b.centerX()<w*.12 || b.centerX()>w*.88) continue;
            // Prefer a player name or OVR line inside the card, not headings/buttons.
            String text=line.getText();
            if(OVR.matcher(text).find() || text.matches(".*[가-힣]{2,4}.*")) {
                if(best==null || b.centerY()>bestY) { best=b; bestY=b.centerY(); }
            }
        }
        return best;
    }
    private Rect closeMark(Bitmap image,List<Text.Line> lines,int w,int h) {
        boolean closeContext=false, batterTab=false, pitcherTab=false;
        // Fast-dismiss only obvious dialogs and the daily check-in sheet.
        for(Text.Line line:lines) {
            String t=line.getText().replace(" ","");
            if(t.contains("출석") || t.contains("보상") || t.contains("보호권") || t.contains("보호아이템")
                || t.contains("이벤트") || t.contains("공지") || t.contains("퀵메뉴") || t.contains("공유하기")
                || t.contains("라인업") || t.contains("게임설정") || t.contains("선수정보")
                || t.contains(LINEUP_IMPACT) || t.contains(LINEUP_PITCHER)) closeContext=true;
            if(t.contains("타자")) batterTab=true;
            if(t.contains("투수")) pitcherTab=true;
        }
        if(batterTab && pitcherTab) closeContext=true;
        if(!closeContext) return null;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox(); if(b==null) continue;
            String t=line.getText().trim().toLowerCase(Locale.ROOT);
            if((t.equals("x") || t.equals("×") || t.equals("✕") || t.equals("✖"))
                && b.centerX()>=gameX(w,h,.55f) && b.centerX()<=gameX(w,h,.99f)
                && b.centerY()>h*.025f && b.centerY()<h*.95f) return b;
        }
        // The settings dialog often renders its X as an image, so OCR misses it.
        // Search only the expected header corner of a recognized dialog.
        boolean settings=exactLabel(lines,"게임 설정") || exactLabel(lines,"게임설정");
        boolean attendance=exactLabel(lines,"출석체크");
        if(settings) {
            Rect cross=findHeaderCross(image,w,h,.74f,.108f);
            if(cross!=null)return cross;
        }
        if(attendance) {
            Rect cross=findHeaderCross(image,w,h,.74f,.108f);
            if(cross!=null)return cross;
        }
        if(exactLabel(lines,"공유하기") || exactLabel(lines,"공유 하기")) {
            Rect cross=findHeaderCross(image,w,h,.958f,.045f);
            if(cross!=null)return cross;
        }
        return null;
    }
    private Rect findHeaderCross(Bitmap image,int w,int h,float gx,float gy) {
        int cx=gameX(w,h,gx),cy=Math.round(h*gy);
        int radius=Math.max(4,Math.round(h*.009f));
        int search=Math.max(radius,Math.round(h*.018f));
        int stride=Math.max(1,Math.round(h*.002f));
        int best=0,bx=0,by=0;
        for(int y=cy-search;y<=cy+search;y+=stride)for(int x=cx-search;x<=cx+search;x+=stride) {
            int diagonal=0,off=0,n=0;
            for(int d=radius/2;d<=radius;d++) {
                int[][] points={{x-d,y-d},{x+d,y+d},{x-d,y+d},{x+d,y-d}};
                for(int[] p:points)if(whitePixel(image,p[0],p[1]))diagonal++;
                if(whitePixel(image,x-d,y) )off++;
                if(whitePixel(image,x+d,y) )off++;
                if(whitePixel(image,x,y-d) )off++;
                if(whitePixel(image,x,y+d) )off++;
                n+=4;
            }
            int score=diagonal-off;
            if(n>0 && diagonal*100>=n*65 && off*100<=n*35 && score>best) {
                best=score;bx=x;by=y;
            }
        }
        return best>0 ? new Rect(bx,by,bx+1,by+1) : null;
    }
    private Decision swipeUp(int w,int h,String message) {
        // Scroll inside the narrow central gray scout-list panel, not its wide background.
        // Reference 2000x1200: x=730, y=912 -> 360. Existing scout purchase taps unchanged.
        int x=gameX(w,h,.25f);
        return new Decision(message,new Rect(x,Math.round(h*.76f),x,Math.round(h*.30f)),false,false,false,true);
    }
    private Rect scoutBrightSpot(Bitmap image,int w,int h) {
        // Sample tiles in the game viewport, looking for a concentrated flash.
        int best=0,bx=0,by=0;
        int tile=Math.max(12,Math.round(h*.10f));
        for(int cy=Math.round(h*.22f);cy<=h*.74f;cy+=tile/2) {
            for(int cx=gameX(w,h,.15f);cx<=gameX(w,h,.85f);cx+=tile/2) {
                int bright=0,total=0;
                for(int dy=-tile/2;dy<tile/2;dy+=4)
                    for(int dx=-tile/2;dx<tile/2;dx+=4) {
                        int x=cx+dx,y=cy+dy;
                        if(x<gameX(w,h,.04f)||x>=gameX(w,h,.96f)||y<0||y>=h)continue;
                        int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                        total++;
                        if(Math.min(r,Math.min(g,b))>=205)bright++;
                    }
                if(total>0 && bright*100/total>best) {
                    best=bright*100/total;bx=cx;by=cy;
                }
            }
        }
        if(best<65)return null;
        return new Rect(bx,by,bx+1,by+1);
    }
    private boolean purpleScoutButton(Bitmap image,int w,int h,float gx,float gy) {
        int cx=gameX(w,h,gx),cy=Math.round(h*gy),purple=0,total=0;
        for(int dy=-12;dy<=12;dy+=3) for(int dx=-25;dx<=25;dx+=5) {
            int x=cx+Math.round(dx*w/1536f),y=cy+Math.round(dy*h/922f);
            if(x<0||x>=w||y<0||y>=h) continue;
            int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            total++;if(b>100 && b>g*1.4f && r>g*1.15f)purple++;
        }
        return total>0 && purple*4>=total;
    }
    private boolean exactLabel(List<Text.Line> lines,String label) {
        for(Text.Line line:lines)if(line.getText().replaceAll("\\s+","").equals(label))return true;
        return false;
    }
    private boolean headerText(List<Text.Line> lines,int w,int h,String label) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerY()<h*.065f && b.centerX()>gameX(w,h,.32f)
                && b.centerX()<gameX(w,h,.68f) && line.getText().replaceAll("\\s+","").contains(label))return true;
        }
        return false;
    }
    private Decision menuButton(List<Text.Line> lines,int w,int h,String label,String message) {
        Rect found=null;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerY()<h*.15f || b.centerY()>h*.92f
                || b.centerX()<gameX(w,h,.08f) || b.centerX()>gameX(w,h,.95f))continue;
            if(!line.getText().replaceAll("\\s+","").equals(label))continue;
            if(found!=null)return wait(message+" · 메뉴 위치 재확인");
            found=b;
        }
        return found==null ? wait(message+" · 메뉴 버튼 판독 대기")
            : new Decision(message,found,false,false,false);
    }
    private Rect comboActionButton(Bitmap image,List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerY()>=h*.84f && b.centerY()<=h*.99f
                && b.centerX()>=gameX(w,h,.38f) && b.centerX()<=gameX(w,h,.85f)
                && line.getText().replaceAll("\\s+","").equals("조합하기"))return b;
        }
        return null;
    }
    private Rect replaceButton(List<Text.Line> lines,int w,int h,boolean rightSide) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerY()<h*.865f || b.centerY()>h*.94f ||
                !line.getText().replaceAll("\\s+","").equals("교체"))continue;
            if(rightSide ? b.centerX()>gameX(w,h,.70f) && b.centerX()<gameX(w,h,.99f)
                         : b.centerX()>gameX(w,h,.36f) && b.centerX()<gameX(w,h,.64f)) return b;
        }
        return null;
    }
    private boolean selectedReplacementPreview(Bitmap image,List<Text.Line> lines,int w,int h) {
        int[] pixels=swapFingerprint(image,w,h,.697f,.17f,.05f,.078f);
        int dark=0, colored=0;
        for(int p:pixels) {
            int r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            int hi=Math.max(r,Math.max(g,b)),lo=Math.min(r,Math.min(g,b));
            if(hi<145)dark++;
            if(hi-lo>35)colored++;
        }
        // The empty silhouette is bright, neutral grey. Real portraits remain textured
        // even when grayscale. OCR of a card-local OVR is an independent confirmation.
        if(dark>=9 || colored>=10)return true;
        if(dark>=3 || colored>=3)for(Text.Line line:lines) {
            Rect box=line.getBoundingBox();
            if(box!=null && box.centerX()>gameX(w,h,.625f) && box.centerX()<gameX(w,h,.76f)
                && box.centerY()>h*.073f && box.centerY()<h*.25f
                && OVR.matcher(line.getText()).find())return true;
        }
        return false;
    }
    private boolean lineupActionPanel(Bitmap image,int w,int h) {
        for(float center:new float[]{.28f,.56f,.85f}) {
            int blue=0,total=0;
            for(int dx=-5;dx<=5;dx++)for(int dy=-2;dy<=2;dy++) {
                int x=gameX(w,h,center+dx*.008f),y=Math.round(h*(.903f+dy*.006f));
                if(x<0||x>=w||y<0||y>=h)continue;
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                total++;if(b>135 && b>r*1.6f && b>g*1.35f)blue++;
            }
            if(total==0 || blue*100<total*55)return false;
        }
        return true;
    }
    private boolean impactProtectionUnavailable(Bitmap image,List<Text.Line> lines,int w,int h) {
        boolean zero=false;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerX()<gameX(w,h,.44f) || b.centerX()>gameX(w,h,.56f)
                || b.centerY()<h*.35f || b.centerY()>h*.41f)continue;
            String t=line.getText().replaceAll("\\s+","").toLowerCase(Locale.ROOT);
            if(t.matches("[x×✕*]?0"))zero=true;
        }
        if(!zero)return false;
        int red=0;
        // Monthly free-use red exclamation appears at the right of the middle free-use row.
        for(int x=gameX(w,h,.55f);x<gameX(w,h,.59f);x+=2)
            for(int y=Math.round(h*.44f);y<Math.round(h*.49f);y+=2) {
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                if(r>150 && r>g*1.8f && r>b*1.5f)red++;
            }
        return red<5;
    }
    private Rect comboGuideClose(Bitmap image,List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerX()<gameX(w,h,.88f) || b.centerY()>h*.12f) continue;
            String t=line.getText().trim().toLowerCase(Locale.ROOT);
            if(t.equals("x") || t.equals("×") || t.equals("✕") || t.equals("✖")) return b;
        }
        if(lineupHelpCloseVisible(image,w,h)) {
            int x=gameX(w,h,.958f),y=Math.round(h*.045f);
            return new Rect(x,y,x+1,y+1);
        }
        return null;
    }
    private boolean lineupHelpCloseVisible(Bitmap image,int w,int h) {
        int cx=gameX(w,h,.958f),cy=Math.round(h*.045f),radius=Math.max(5,Math.round(h*.014f));
        int a=0,b=0,n=0,off=0;
        for(int i=-radius;i<=radius;i++) {
            if(Math.abs(i)<radius/3)continue;
            boolean aa=false,bb=false;
            for(int d=-2;d<=2;d++) {
                aa|=whitePixel(image,cx+i,cy+i+d);
                bb|=whitePixel(image,cx+i,cy-i+d);
            }
            if(aa)a++;if(bb)b++;if(whitePixel(image,cx+i,cy))off++;n++;
        }
        return n>0 && a*100>=n*55 && b*100>=n*55 && off*100<n*65;
    }
    private boolean whitePixel(Bitmap image,int x,int y) {
        if(x<0||x>=image.getWidth()||y<0||y>=image.getHeight())return false;
        int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
        return Math.min(r,Math.min(g,b))>=185 && Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<=45;
    }
    private int[] swapFingerprint(Bitmap image,int w,int h,float gx,float gy,float rx,float ry) {
        int[] values=new int[81];int k=0;
        for(int j=0;j<9;j++)for(int i=0;i<9;i++) {
            int x=gameX(w,h,gx+rx*(i-4)/4f),y=Math.round(h*(gy+ry*(j-4)/4f));
            values[k++]=image.getPixel(Math.max(0,Math.min(w-1,x)),Math.max(0,Math.min(h-1,y)));
        }
        return values;
    }
    private int swapDifference(int[] a,int[] b) {
        int sum=0;
        for(int i=0;i<a.length;i++) {
            sum+=Math.abs(((a[i]>>16)&255)-((b[i]>>16)&255));
            sum+=Math.abs(((a[i]>>8)&255)-((b[i]>>8)&255));
            sum+=Math.abs((a[i]&255)-(b[i]&255));
        }
        return sum/(a.length*3);
    }
    private boolean replacementTilePresent(Bitmap image,int w,int h,float gx) {
        int[] pixels=swapFingerprint(image,w,h,gx,.624f,.035f,.05f);
        int n=0;
        for(int p:pixels) {
            int rr=(p>>16)&255,gg=(p>>8)&255,bb=p&255;
            if(Math.max(rr,Math.max(gg,bb))>95)n++;
        }
        return n>=10;
    }
    private boolean activePitcherTab(Bitmap image,int w,int h) {return blueLineupTab(image,w,h,.375f);}
    private boolean activeBatterTab(Bitmap image,int w,int h) {return blueLineupTab(image,w,h,.125f);}
    private boolean blueLineupTab(Bitmap image,int w,int h,float gx) {
        int[] pixels=swapFingerprint(image,w,h,gx,.086f,.09f,.014f);
        int blue=0;
        for(int p:pixels){int r=(p>>16)&255,g=(p>>8)&255,b=p&255;if(b>70&&b>r*1.7f&&b>g*1.18f)blue++;}
        return blue>=30;
    }
    private boolean starterImpactVisible(Bitmap image,int w,int h,float gx,float gy) {
        return comboTileGrade(image,null,w,h,gameX(w,h,gx),Math.round(h*gy))==1;
    }
    private boolean replacementLineupTilePresent(Bitmap image,int w,int h,float gx,float gy) {
        int[] pixels=swapFingerprint(image,w,h,gx,gy,.035f,.045f);
        int dark=0;
        for(int p:pixels)if(Math.max((p>>16)&255,Math.max((p>>8)&255,p&255))<150)dark++;
        return dark>=15;
    }
    private boolean replacementPreviewColored(Bitmap image,int w,int h) {
        int cx=gameX(w,h,.697f),cy=Math.round(h*.17f),n=0,colored=0;
        for(int y=cy-Math.round(h*.06f);y<=cy+Math.round(h*.06f);y+=3)
            for(int x=cx-Math.round(h*.04f);x<=cx+Math.round(h*.04f);x+=3) {
                if(x<0||x>=w||y<0||y>=h)continue;
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                if(Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))>35)colored++;
                n++;
            }
        return n>0 && colored*12>=n;
    }
    private int gameX(int w,int h,float x) {
        float viewport=Math.min(w,h*(830f/922f));
        return Math.round((w-viewport)*.5f+viewport*x);
    }
    private float quickY(int h) {
        // Shift only the quick-menu touch point by approximately one centimetre.
        float ydpi=android.content.res.Resources.getSystem().getDisplayMetrics().ydpi;
        return .0325f+(ydpi/2.54f)/Math.max(1,h);
    }
    private Decision gamePoint(String message,int w,int h,float x,float y) {
        int px=gameX(w,h,x), py=Math.round(h*y);
        return new Decision(message,new Rect(px,py,px+1,py+1),false,false,false);
    }
    private boolean attendanceAlertTitle(List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerY()>h*.25f && b.centerY()<h*.48f
                && b.centerX()>gameX(w,h,.32f) && b.centerX()<gameX(w,h,.68f)
                && line.getText().replaceAll("\\s+","").equals("알림"))return true;
        }
        return false;
    }
    private boolean attendanceCalendar(List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerY()<h*.25f && b.centerX()>gameX(w,h,.18f)
                && b.centerX()<gameX(w,h,.82f)
                && line.getText().replaceAll("\\s+","").contains("출석체크"))return true;
        }
        return false;
    }
    private Rect attendancePopupConfirm(List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerX()>gameX(w,h,.32f) && b.centerX()<gameX(w,h,.68f)
                && b.centerY()>h*.54f && b.centerY()<h*.76f
                && line.getText().replaceAll("\\s+","").equals("확인"))return b;
        }
        return null;
    }
    private Rect attendanceDialogConfirm(List<Text.Line> lines,int w,int h) {
        Rect best=null;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerX()<gameX(w,h,.27f) || b.centerX()>gameX(w,h,.73f)
                || b.centerY()<h*.35f || b.centerY()>h*.96f)continue;
            String t=line.getText().replaceAll("\\s+","");
            if(t.equals("확인") || t.equals("확인하기")) {
                if(best==null || b.centerY()>best.centerY())best=b;
            }
        }
        return best;
    }
    private Rect attendanceReceiveButton(List<Text.Line> lines,int w,int h) {
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerY()<h*.33f || b.centerY()>h*.96f)continue;
            String t=line.getText().replaceAll("\\s+","");
            if(t.equals("모두받기")||t.equals("받기")||t.equals("수령하기")||t.equals("보상받기")) return b;
        }
        return null;
    }
    private boolean firstAttendanceClaimed(Bitmap image,int w,int h) {
        int yellow=0;
        for(int y=(int)(h*.31f);y<(int)(h*.36f);y+=2)
            for(int x=gameX(w,h,.272f);x<gameX(w,h,.285f);x+=2) {
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                if(r>170 && g>125 && b<110) yellow++;
            }
        return yellow>=4;
    }
    private Rect singleReserve(List<Text.Line> lines,int w,int h) {
        Rect found=null;
        for (Text.Line line:lines) {
            Rect b=line.getBoundingBox(); if(b==null || b.centerY()<h*.50 || b.centerY()>h*.85) continue;
            if (!OVR.matcher(line.getText()).find()) continue;
            if(found!=null) return null;
            found=b;
        }
        return found;
    }
    private Rect lowestReserve(List<Text.Line> lines,int w,int h) {
        Rect found=null; int lowest=100;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerY()<h*.52 || b.centerY()>h*.82
                || b.centerX()<w*.10 || b.centerX()>w*.90) continue;
            Matcher match=OVR.matcher(line.getText());
            if(!match.find()) continue;
            int ovr=Integer.parseInt(match.group(1));
            if(ovr<lowest) {lowest=ovr;found=b;}
        }
        return found;
    }
    private int selectedComboCards(Bitmap image,List<Text.Line> lines,int w,int h) {
        int count=0;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b!=null && b.centerY()>h*.17 && b.centerY()<h*.38
                && b.centerX()>gameX(w,h,.25f) && b.centerX()<gameX(w,h,.75f) && OVR.matcher(line.getText()).find()) count++;
        }
        int visible=0;
        for(float slot:new float[]{.28f,.39f,.50f}) {
            int cx=gameX(w,h,slot),dark=0,total=0;
            for(int y=(int)(h*.31f);y<(int)(h*.34f);y+=2)
                for(int x=cx-12;x<=cx+12;x+=2) {
                    if(x<0 || x>=w) continue;
                    int p=image.getPixel(x,y);
                    if(Math.max((p>>16)&255,Math.max((p>>8)&255,p&255))<125) dark++;
                    total++;
                }
            if(total==0 || dark*4<total) break;
            visible++;
        }
        return visible>0 ? visible : count;
    }
    private boolean reserveTileVisible(Bitmap image,int w,int h,int cx,int cy) {
        int lit=0,n=0,step=Math.max(1,Math.round(h/310f));
        for(int y=cy-Math.round(h*.055f);y<cy+Math.round(h*.053f);y+=step)
            for(int x=cx-Math.round(h*.037f);x<cx+Math.round(h*.037f);x+=step) {
                if(x<0||x>=w||y<0||y>=h)continue;
                int p=image.getPixel(x,y);
                if(Math.max((p>>16)&255,Math.max((p>>8)&255,p&255))>100)lit++;
                n++;
            }
        return n>0 && lit*100>=n*10;
    }
    // Count distinct star shapes in the upper strip, not merely gold pixels.
    // Ordinary bronze/blue/gold stars are counted; pink signature stars are
    // already excluded by comboTileGrade, including the five-star signature.
    private int regularStars(Bitmap image,int w,int h,int cx,int cy) {
        int rx=Math.round(h*.040f), top=cy-Math.round(h*.065f), bottom=cy-Math.round(h*.049f);
        int minHeight=Math.max(2,Math.round(h*.003f)), minWidth=Math.max(2,Math.round(h*.003f));
        int run=0,count=0;
        for(int x=cx-rx;x<=cx+rx;x++) {
            int hits=0;
            if(x>=0&&x<w)for(int y=Math.max(0,top);y<Math.min(h,bottom);y++) {
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                boolean gold=r>150&&g>115&&b<140&&r-b>45&&g-b>35;
                boolean blue=b>140&&g>90&&b>r*1.35f&&g>r*1.12f;
                boolean bronze=r>120&&g>65&&r>g*1.14f&&g>b*1.12f;
                if(gold||blue||bronze)hits++;
            }
            if(hits>=minHeight)run++;
            else {if(run>=minWidth)count++;run=0;}
        }
        if(run>=minWidth)count++;
        return count>=1&&count<=5?count:0;
    }
    private Rect nextComboCard(Bitmap image,List<Text.Line> lines,int w,int h,int selectedIndex,int tier) {
        Rect best=null;int lowest=101,bestStars=7;
        for(int row=0;row<2;row++) for(int col=0;col<9;col++) {
            float gx=.057f+col*.1105f,gy=row==0?.678f:.819f;
            int cx=gameX(w,h,gx),cy=Math.round(h*gy);
            Rect slot=new Rect(cx,cy,cx+1,cy+1);
            int ovr=100;
            for(Text.Line line:lines) {
                Rect box=line.getBoundingBox();
                if(box==null || Math.abs(box.centerX()-cx)>h*.048f
                    || box.centerY()<cy-h*.075f || box.centerY()>cy-h*.015f)continue;
                Matcher match=OVR.matcher(line.getText());
                if(match.find())ovr=Math.min(ovr,Integer.parseInt(match.group(1)));
            }
            if(ovr==100 && !reserveTileVisible(image,w,h,cx,cy))continue;
            if(comboPositions.contains(cardPosition(slot,w,h)))continue;
            int yellow=0;
            for(int y=cy-10;y<=cy+10;y+=2)for(int x=cx-16;x<=cx+16;x+=2) {
                if(x<0||x>=w||y<0||y>=h)continue;
                int p=image.getPixel(x,y),rr=(p>>16)&255,gg=(p>>8)&255,bb=p&255;
                if(rr>190&&gg>145&&bb<75)yellow++;
            }
            if(yellow>=16)continue;
            int grade=comboTileGrade(image,lines,w,h,cx,cy);
            if(grade==-1){comboUncertainImpactSeen=true;continue;}
            if(selectedIndex==2) {
                if(grade!=1)continue;
                if(ovr==100)ovr=99;
                if(ovr<lowest){lowest=ovr;best=slot;}
            } else {
                if(grade!=0)continue;
                int stars=regularStars(image,w,h,cx,cy);
                if(ovr==100) {comboUncertainImpactSeen=true;continue;}
                // OVR-confirmed regular cards with unreadable stars remain a
                // last resort in tier 5, rather than being silently discarded.
                int rank=stars==0?6:stars;
                if((tier<5 && rank>tier) || (tier==5 && rank>6))continue;
                if(rank<bestStars || (rank==bestStars && ovr<lowest)) {
                    bestStars=rank;lowest=ovr;best=slot;
                }
            }
        }
        return best;
    }
    // Card-local classification. 1=Impact, 0=regular, -1=uncertain, -2=other special.
    // Official card art uses concept emblems; the observed Impact thumbnails also have
    // a lime/black upper background and gold stars. Never use the club badge alone.
    private static final String[] IMPACT_CONCEPTS={"가을사나이","여름사나이","빅게임헌터",
        "얼리스타터","슬로우스타터","비fa다년계약","라이징스타","프랜차이즈",
        "신인왕","추억의선수","war상위"};
    private boolean closeConceptMatch(String text,String concept) {
        if(text.contains(concept))return true;
        if(concept.length()<5)return false;
        for(int i=0;i+concept.length()<=text.length();i++) {
            int errors=0;
            for(int j=0;j<concept.length();j++)
                if(text.charAt(i+j)!=concept.charAt(j))errors++;
            if(errors<=1)return true;
        }
        return false;
    }
    private int comboTileGrade(Bitmap image,List<Text.Line> lines,int w,int h,int cx,int cy) {
        int rx=Math.max(6,Math.round(h*.043f)), top=cy-Math.round(h*.059f);
        int bottom=cy+Math.round(h*.035f), green=0,total=0,left=0,right=0;
        int[] bands=new int[3];
        int step=Math.max(1,Math.round(h/460f));
        for(int y=top;y<bottom;y+=step)for(int x=cx-rx;x<cx+rx;x+=step) {
            if(x<0||x>=w||y<0||y>=h)continue;
            int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;total++;
            if(g>=105 && r>=65 && g>=r*.85f && g-b>=42 && r-b>=15 && b<=140) {
                green++;bands[Math.min(2,(y-top)*3/Math.max(1,bottom-top))]++;
                if(x<cx-rx*.27f)left++;
                if(x>cx+rx*.27f)right++;
            }
        }
        if(total==0)return -1;
        int gold=0,pink=0,starTotal=0;
        for(int y=cy-Math.round(h*.065f);y<cy-Math.round(h*.049f);y+=Math.max(1,step/2))
            for(int x=cx-Math.round(h*.034f);x<cx+Math.round(h*.034f);x+=Math.max(1,step/2)) {
                if(x<0||x>=w||y<0||y>=h)continue;
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;starTotal++;
                if(r>150 && g>115 && b<140 && r-b>45 && g-b>35)gold++;
                if(r>145 && b>95 && r>g*1.4f && b>g*1.2f)pink++;
            }
        boolean name=false,year=false,other=false,explicit=false;
        if(lines!=null)for(Text.Line line:lines) {
            Rect box=line.getBoundingBox();
            if(box==null || Math.abs(box.centerX()-cx)>rx
                || box.centerY()<cy-h*.060f || box.centerY()>cy+h*.070f
                || box.width()>rx*2.6f)continue;
            String t=line.getText().replaceAll("\\s+","").toLowerCase(Locale.ROOT);
            if(t.contains("시그니처")||t.contains("골든글러브")||t.contains("국가대표")
                ||t.contains("signature"))other=true;
            if(t.contains("임팩트")||t.contains("impact"))explicit=true;
            // Impact thumbnails show the player name without a season year.
            if(t.matches(".*[가-힣]{2,5}.*"))name=true;
            if(t.matches(".*(?:['’]\\d{2}|(?:19|20)\\d{2}|\\d{2}[가-힣]{2,4}).*")
                ||t.contains("season")||t.contains("live"))year=true;
        }
        if(other || (starTotal>0 && pink*100>=starTotal*8))return -2;
        if(explicit)return 1;
        boolean goldStars=starTotal>0 && gold*100>=starTotal*9;
        boolean broadLime=green*100>=total*8 && bands[0]*100>=total*2
            && bands[1]*100>=total*2 && left*100>=total && right*100>=total;
        boolean distributedLime=green*100>=total*5 && bands[0]>0 && bands[1]>0
            && left>0 && right>0;
        if(broadLime && goldStars)return 1;
        if(name && !year && distributedLime && goldStars)return 1;
        // Ordinary cards can have gold stars or a green uniform. Require
        // distributed card-frame color before treating them as possible Impact.
        if(broadLime || (distributedLime && goldStars && !year))return -1;
        if(year || name || regularStars(image,w,h,cx,cy)>0)return 0;
        // Unreadable tiles without Impact-frame evidence are not Impact.
        return 0;
    }
    private int impactGreenPixels(Bitmap image,int w,int h,int cx,int cy) {
        int green=0;
        for(int y=cy-(int)(h*.060f);y<cy+(int)(h*.054f);y+=3)
            for(int x=cx-(int)(w*.023f);x<cx+(int)(w*.023f);x+=3) {
                if(x<0||x>=w||y<0||y>=h)continue;
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                if(g>75 && g>r*1.15f && g>b*.90f)green++;
            }
        return green;
    }
    /** Returns a high-confidence toggle rectangle next to the OCR label. */
    private Rect teamExclusionSwitch(Bitmap image,Rect label,int w,int h) {
        if(label==null) return null;
        int left=Math.max(0,label.right+(int)(w*.004));
        int right=Math.min(w,label.right+(int)(w*.075));
        int cy=label.centerY();
        int top=Math.max(0,cy-(int)(h*.035)), bottom=Math.min(h,cy+(int)(h*.035));
        int minX=w,minY=h,maxX=-1,maxY=-1;
        for(int y=top;y<bottom;y++) for(int x=left;x<right;x++) {
            int p=image.getPixel(x,y), r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            // The UI switch is a small, low-saturation gray track with a bright thumb.
            int hi=Math.max(r,Math.max(g,b)), lo=Math.min(r,Math.min(g,b));
            if(hi-lo<30 && hi>95 && hi<235) {
                minX=Math.min(minX,x); maxX=Math.max(maxX,x);
                minY=Math.min(minY,y); maxY=Math.max(maxY,y);
            }
        }
        if(maxX<minX || maxX-minX<Math.max(8,w*.012) || maxY-minY<Math.max(5,h*.012)) return null;
        return new Rect(minX,minY,maxX+1,maxY+1);
    }
    /** -1 unknown, 0 off (thumb left), 1 on (thumb right). */
    private int teamExclusionSwitchState(Bitmap image,Rect track) {
        int midY=track.centerY(), split=track.centerX();
        int leftBright=0,rightBright=0,leftSamples=0,rightSamples=0;
        int inset=Math.max(1,track.height()/5);
        for(int y=track.top+inset;y<track.bottom-inset;y++) for(int x=track.left;x<track.right;x++) {
            int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            if(Math.abs(r-g)<24 && Math.abs(g-b)<24 && r>175) {
                if(x<split) leftBright++; else rightBright++;
            }
            if(x<split) leftSamples++; else rightSamples++;
        }
        int total=leftBright+rightBright;
        if(total<Math.max(3,(track.width()*track.height())/100)) return -1;
        if(leftBright>rightBright*1.35) return 0;
        if(rightBright>leftBright*1.35) return 1;
        return -1;
    }
    private boolean protectionApplied(Bitmap image,int w,int h) {
        // The reference screen shows a lime shield in the right Additional Effect slot.
        int green=0;
        for(int y=(int)(h*.435);y<Math.min(h,(int)(h*.495));y+=2)
            for(int x=(int)(w*.592);x<Math.min(w,(int)(w*.627));x+=2) {
                int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
                if(g>100 && g>r*1.25 && g>b*1.15) green++;
            }
        return green>=8;
    }
    private Rect playerNamed(List<Text.Line> lines,int w,int h,String wanted) {
        Rect best=null; int bestScore=Integer.MAX_VALUE;
        for(Text.Line line:lines) {
            Rect b=line.getBoundingBox();
            if(b==null || b.centerY()<h*.10 || b.centerY()>h*.88
                || b.centerX()<w*.08 || b.centerX()>w*.92) continue;
            String text=line.getText().replace(" ","").replace("　","");
            if(!text.contains(wanted)) continue;
            int score=Math.abs(b.centerY()-(int)(h*.50));
            if(score<bestScore) {best=b;bestScore=score;}
        }
        return best;
    }
    private int cardPosition(Rect b,int w,int h) {
        int col=Math.max(0,b.centerX()/Math.max(1,(int)(w*.045)));
        int row=Math.max(0,b.centerY()/Math.max(1,(int)(h*.14)));
        return row*100+col;
    }
    private boolean isImpactCard(Bitmap image,Rect textBox,String text,int w,int h) {
        String normalized=text.toLowerCase(Locale.ROOT);
        if(normalized.contains("impact") || normalized.contains("임팩트")) return true;
        int cx=textBox.centerX(), cy=textBox.centerY();
        int left=Math.max(0,cx-(int)(w*.015)), right=Math.min(w,cx+(int)(w*.045));
        int top=Math.max(0,cy+(int)(h*.01)), bottom=Math.min(h,cy+(int)(h*.09));
        int green=0,total=0;
        for(int y=top;y<bottom;y+=3) for(int x=left;x<right;x+=3) {
            int p=image.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            if(g>90 && g>r*1.22 && g>b*1.08) green++;
            total++;
        }
        return total>0 && green/(float)total>.07f;
    }
    private Rect greenCard(Bitmap im) {
        int w=im.getWidth(),h=im.getHeight(),count=0;long xsum=0,ysum=0;
        int minX=w,maxX=0,minY=h,maxY=0;
        for(int y=(int)(h*.08);y<h*.47;y+=4) for(int x=(int)(w*.23);x<w*.77;x+=4) {
            int p=im.getPixel(x,y),r=(p>>16)&255,g=(p>>8)&255,b=p&255;
            if(g>95 && g>r*1.3 && g>b*1.1) {
                count++;xsum+=x;ysum+=y;minX=Math.min(minX,x);maxX=Math.max(maxX,x);
                minY=Math.min(minY,y);maxY=Math.max(maxY,y);
            }
        }
        if(count<80 || maxX-minX>w*.15 || maxY-minY>h*.35) return null;
        int x=(int)(xsum/count),y=(int)(ysum/count);
        return new Rect(x,y,x+1,y+1);
    }
    private Decision point(String message,int w,int h,float x,float y) {
        int centerX=(int)(w/2f+(x-.5f)*Math.min(w,h*.9f));
        int centerY=(int)(y*h);
        return new Decision(message,new Rect(centerX,centerY,centerX+1,centerY+1),false,false,false);
    }
    private Decision stop(String s) {return new Decision(s,null,false,true,false);}
    private Decision wait(String s) {return new Decision(s,null,true,false,false);}
}
