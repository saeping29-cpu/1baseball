package com.example.automotion;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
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
    private int reviewAt = -1;
    private boolean reviewPending;
    private int approvedRound = -1;
    private boolean reviewMode;
    private int reviewSearchToken;
    private TextView liveCardStatus;
    private boolean foundWantedCard;
    private boolean pollInFlight;
    private int playbackRound;
    private int playbackTimes;
    private static final int MAX_STROKES = 200;
    private int recordingScreenWidth;
    private int recordingScreenHeight;
    private int playbackSourceWidth;
    private int playbackSourceHeight;
    private int playbackTargetWidth;
    private int playbackTargetHeight;
    private AutoPilot pilot;
    private final java.util.ArrayDeque<String> pilotHistory = new java.util.ArrayDeque<>();
    private int pilotToken;
    private TextView pilotStatus;
    private int pilotCaptureFailures;
    private int pilotGestureFailures;
    private long pilotLastTap;
    private int pilotFrameWidth;
    private int pilotFrameHeight;

    private static final class TapSnapshot {
        final int width, height, left, top, regionWidth, regionHeight;
        final int[] pixels = new int[32 * 24];
        TapSnapshot(Bitmap image, int centerX, int centerY) {
            width=image.getWidth(); height=image.getHeight();
            regionWidth=Math.max(160,width/5); regionHeight=Math.max(120,height/5);
            left=Math.max(0,Math.min(width-1,centerX-regionWidth/2));
            top=Math.max(0,Math.min(height-1,centerY-regionHeight/2));
            for(int row=0;row<24;row++) for(int col=0;col<32;col++) {
                int x=Math.min(width-1,left+(col*regionWidth/32));
                int y=Math.min(height-1,top+(row*regionHeight/24));
                pixels[row*32+col]=image.getPixel(x,y);
            }
        }
        double changedFraction(Bitmap after) {
            if(after.getWidth()!=width || after.getHeight()!=height) return 1.0;
            int changed=0, sampled=0;
            for(int row=0;row<24;row++) for(int col=0;col<32;col++) {
                int x=Math.min(width-1,left+(col*regionWidth/32));
                int y=Math.min(height-1,top+(row*regionHeight/24));
                // The live status overlay occupies the top-right corner; ignore it.
                if(width>height && x>width*.78 && y<height*.18) continue;
                int a=pixels[row*32+col], b=after.getPixel(x,y);
                int delta=Math.abs(Color.red(a)-Color.red(b))+Math.abs(Color.green(a)-Color.green(b))
                    +Math.abs(Color.blue(a)-Color.blue(b));
                if(delta>=72) changed++;
                sampled++;
            }
            return sampled==0?0:(double)changed/sampled;
        }
    }

    public void startAutoPilot() {
        stop();
        pilot = new AutoPilot();
        pilotHistory.clear();
        int token = ++pilotToken;
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        pilotStatus = new TextView(this);
        pilotStatus.setText("화면 판단 시작 · 알 수 없는 화면에서 중지");
        pilotStatus.setTextColor(Color.WHITE);
        pilotStatus.setBackgroundColor(0xDD102030);
        controls.addView(pilotStatus);
        Button stopButton = new Button(this);
        stopButton.setText("■ 자동 진행 중지");
        stopButton.setOnClickListener(v -> stop());
        controls.addView(stopButton);
        show(controls,-2,-2,Gravity.TOP | Gravity.END);
        handler.postDelayed(() -> scanPilot(token), 300);
    }

    private void scanPilot(int token) {
        if (pilot == null || token != pilotToken) return;
        if (SystemClock.uptimeMillis() - pilotLastTap < 450) {
            handler.postDelayed(() -> scanPilot(token), 300); return;
        }
        takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback() {
            @Override public void onFailure(int errorCode) { retryPilotCapture(token, "화면 캡처 실패"); }
            @Override public void onSuccess(ScreenshotResult result) {
                HardwareBuffer buffer=result.getHardwareBuffer();
                Bitmap wrapped=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                Bitmap copy=wrapped==null?null:wrapped.copy(Bitmap.Config.ARGB_8888,false);
                buffer.close();
                if(copy==null) { retryPilotCapture(token, "화면 복사 실패"); return; }
                pilotCaptureFailures=0;
                pilotFrameWidth=copy.getWidth();
                pilotFrameHeight=copy.getHeight();
                AutoPilot active=pilot;
                if(active==null || token!=pilotToken) { copy.recycle(); return; }
                active.inspect(copy, decision -> {
                    if(token!=pilotToken || pilot!=active) { copy.recycle(); return; }
                    pilotHistory.addLast(decision.message);
                    while(pilotHistory.size()>5) pilotHistory.removeFirst();
                    StringBuilder recent=new StringBuilder();
                    for(String line:pilotHistory) recent.append(line).append('\n');
                    pilotStatus.setText(recent.toString().trim());
                    if(decision.stop) { copy.recycle(); pilotPause(decision.message); return; }
                    if(decision.wait) {copy.recycle();handler.postDelayed(() -> scanPilot(token),450);return;}
                    if(decision.resetText) {
                        copy.recycle();
                        focusResetField(token);
                        return;
                    }
                    if(decision.tap==null) {copy.recycle();pilotPause("터치 위치 없음");return;}
                    pilotLastTap=SystemClock.uptimeMillis();
                    if(decision.swipe) {copy.recycle();swipePilot(decision.tap,token);}
                    else {
                        // Switch actions are non-idempotent: an unchanged whole-screen
                        // fingerprint must NEVER cause a second toggle.
                        boolean retryTap=!(decision.message.contains("구매")
                            || decision.message.contains("초기화")
                            || decision.message.contains("조합")
                            || decision.message.contains("보호권")
                            || decision.message.contains("확인")
                            || decision.message.contains("무료")
                            || decision.message.contains(" X")
                            || decision.message.contains("카드 선택")
                            || decision.message.contains("선택")
                            || decision.message.contains("선호 구단 제외")
                            || decision.message.contains("카드 선택")
                            || (decision.message.contains("선택") && !decision.message.contains("확인")));
                        tapPilot(decision.tap,token,copy,retryTap);copy.recycle();
                    }
                });
            }
        });
    }
    private void retryPilotCapture(int token, String reason) {
        if (pilot == null || token != pilotToken) return;
        pilotCaptureFailures = Math.min(pilotCaptureFailures + 1, 8);
        long delay = Math.min(500L * pilotCaptureFailures, 4000L);
        if (pilotStatus != null) pilotStatus.setText(reason + " · " + (delay/1000f) + "초 후 재시도 (" + pilotCaptureFailures + ")");
        handler.postDelayed(() -> scanPilot(token), delay);
    }
    private void swipePilot(android.graphics.Rect pathBox,int token) {
        android.graphics.Point screen=new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(screen);
        float sx=pathBox.left*screen.x/(float)Math.max(1,pilotFrameWidth);
        float sy=pathBox.top*screen.y/(float)Math.max(1,pilotFrameHeight);
        float ex=pathBox.right*screen.x/(float)Math.max(1,pilotFrameWidth);
        float ey=pathBox.bottom*screen.y/(float)Math.max(1,pilotFrameHeight);
        Path path=new Path();path.moveTo(sx,sy);path.lineTo(ex,ey);
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path,0,320)).build();
        if(!dispatchGesture(gesture,new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g) {
                handler.postDelayed(() -> scanPilot(token),250);
            }
            @Override public void onCancelled(GestureDescription g) {retryPilotGesture(token,"스크롤 취소");}
        },handler)) retryPilotGesture(token,"스크롤 실행 실패");
    }
    private void tapPilot(android.graphics.Rect box,int token,Bitmap beforeFrame,boolean retryTap) {
        android.graphics.Point screen=new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(screen);
        int tapX=Math.max(1,Math.min(screen.x-2,Math.round(box.centerX()*screen.x/(float)Math.max(1,pilotFrameWidth))));
        int tapY=Math.max(1,Math.min(screen.y-2,Math.round(box.centerY()*screen.y/(float)Math.max(1,pilotFrameHeight))));
        TapSnapshot baseline=new TapSnapshot(beforeFrame,box.centerX(),box.centerY());
        if(pilotStatus!=null) pilotStatus.setText("터치 시도 ("+tapX+", "+tapY+") · "+pilotStatus.getText());
        Path p=new Path();p.moveTo(tapX,tapY);
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(p,0,65)).build();
        if(!dispatchGesture(gesture,new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g) {
                pilotGestureFailures=0;
                handler.postDelayed(() -> verifyPilotTap(baseline,gesture,token,retryTap),500);
            }
            @Override public void onCancelled(GestureDescription g) { retryPilotGesture(token,"터치 취소"); }
        },handler)) retryPilotGesture(token,"터치 실행 실패");
    }

    private void retryPilotGesture(int token,String reason) {
        if(pilot==null || token!=pilotToken)return;
        if(++pilotGestureFailures>=5) {
            pilotPause(reason+" · 연속 5회 실패");
            return;
        }
        if(pilotStatus!=null)pilotStatus.setText(reason+" · 화면 재확인");
        handler.postDelayed(() -> scanPilot(token),700);
    }

    private void verifyPilotTap(TapSnapshot before,GestureDescription gesture,int token,boolean retryTap) {
        if(pilot==null || token!=pilotToken) return;
        takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback() {
            @Override public void onFailure(int errorCode) { scanPilot(token); }
            @Override public void onSuccess(ScreenshotResult result) {
                HardwareBuffer buffer=result.getHardwareBuffer();
                Bitmap wrapped=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                Bitmap after=wrapped==null?null:wrapped.copy(Bitmap.Config.ARGB_8888,false);
                buffer.close();
                if(after==null || pilot==null || token!=pilotToken) {
                    if(after!=null) after.recycle();
                    scanPilot(token); return;
                }
                boolean unchanged=before.changedFraction(after)<0.03;
                after.recycle();
                if(!unchanged || !retryTap) { scanPilot(token); return; }
                if(pilotStatus!=null) pilotStatus.setText("화면 변화 없음 · 탭 1회 재시도");
                pilotLastTap=SystemClock.uptimeMillis();
                if(!dispatchGesture(gesture,new GestureResultCallback(){
                    @Override public void onCompleted(GestureDescription g) {
                        handler.postDelayed(() -> scanPilot(token),500);
                    }
                    @Override public void onCancelled(GestureDescription g) { pilotPause("재시도 터치가 취소됨"); }
                },handler)) pilotPause("재시도 터치 실행 실패");
            }
        });
    }
    private boolean resetActive(int token) { return pilot!=null && token==pilotToken; }

    private void resetTap(int x,int y,int token,Runnable next) {
        if(!resetActive(token))return;
        Path path=new Path();path.moveTo(x,y);
        GestureDescription gesture=new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path,0,90)).build();
        if(!dispatchGesture(gesture,new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g) {
                handler.postDelayed(() -> {if(resetActive(token))next.run();},650);
            }
            @Override public void onCancelled(GestureDescription g) {
                if(resetActive(token))pilotPause("초기화 터치 취소");
            }
        },handler))pilotPause("초기화 터치 실패");
    }

    private void focusResetField(int token) {
        android.graphics.Point screen=new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(screen);
        try {
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("초기화 문구","COM2US PROBASEBALL"));
        } catch (RuntimeException e) {
            pilotPause("클립보드 준비 실패");return;
        }
        if(pilotStatus!=null)pilotStatus.setText("초기화 입력칸 열기");
        resetTap(screen.x/2,Math.round(screen.y*.473f),token,() ->
            resetTap(Math.round(screen.x*.829f),Math.round(screen.y*.526f),token,() ->
                findResetClipboard(token,0)));
    }

    private void findResetClipboard(int token,int attempt) {
        if(!resetActive(token))return;
        if(attempt>=6) {pilotPause("키보드 클립보드에서 초기화 문구를 찾지 못함");return;}
        takeScreenshot(Display.DEFAULT_DISPLAY,getMainExecutor(),new TakeScreenshotCallback(){
            @Override public void onFailure(int error) {
                handler.postDelayed(() -> findResetClipboard(token,attempt+1),400);
            }
            @Override public void onSuccess(ScreenshotResult result) {
                HardwareBuffer buffer=result.getHardwareBuffer();
                Bitmap wrapped=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
                Bitmap image=wrapped==null?null:wrapped.copy(Bitmap.Config.ARGB_8888,false);
                buffer.close();
                if(image==null) {findResetClipboard(token,attempt+1);return;}
                int height=image.getHeight();
                com.google.mlkit.vision.text.TextRecognizer reader=
                    com.google.mlkit.vision.text.TextRecognition.getClient(
                        new com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions.Builder().build());
                reader.process(com.google.mlkit.vision.common.InputImage.fromBitmap(image,0))
                    .addOnSuccessListener(text -> {
                        if(!resetActive(token))return;
                        android.graphics.Rect match=null;
                        for(com.google.mlkit.vision.text.Text.TextBlock block:text.getTextBlocks())
                            for(com.google.mlkit.vision.text.Text.Line line:block.getLines()) {
                                android.graphics.Rect box=line.getBoundingBox();
                                String value=line.getText().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]","");
                                if(box!=null && box.centerY()>height*.50f && value.contains("COM2USPROBASEBALL"))match=box;
                            }
                        if(match==null) {handler.postDelayed(() -> findResetClipboard(token,attempt+1),400);return;}
                        android.graphics.Point screen=new android.graphics.Point();
                        windows.getDefaultDisplay().getRealSize(screen);
                        resetTap(match.centerX(),match.centerY(),token,() ->
                            resetTap(Math.round(screen.x*.96f),Math.round(screen.y*.452f),token,() -> scanPilot(token)));
                    })
                    .addOnFailureListener(e -> handler.postDelayed(() -> findResetClipboard(token,attempt+1),400))
                    .addOnCompleteListener(t -> {reader.close();image.recycle();});
            }
        });
    }
    private void pilotPause(String message) {
        if(pilot!=null) pilot.close();
        pilot=null;++pilotToken;
        if(pilotStatus!=null)pilotStatus.setText(message+" · 자동 진행 중지");
    }
    private boolean swapping;
    private int swapStage;
    private int swapToken;
    private int swapCaptureFailures;
    private TextView swapStatus;

    public void startVisualSwap() {
        stop();
        swapping = true;
        swapStage = 0;
        int token = ++swapToken;
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        swapStatus = new TextView(this);
        swapStatus.setText("라인업 교체 화면 확인 중");
        swapStatus.setTextColor(Color.WHITE);
        swapStatus.setBackgroundColor(0xDD102030);
        controls.addView(swapStatus);
        Button stop = new Button(this);
        stop.setText("■ 교체 중지");
        stop.setOnClickListener(v -> stop());
        controls.addView(stop);
        show(controls, -2, -2, Gravity.TOP | Gravity.END);
        handler.postDelayed(() -> scanSwap(token), 400);
    }

    private void scanSwap(int token) {
        if (!swapping || token != swapToken) return;
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onFailure(int error) { retrySwapCapture(token); }
            @Override public void onSuccess(ScreenshotResult result) {
                HardwareBuffer buffer = result.getHardwareBuffer();
                Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                Bitmap copy = wrapped == null ? null : wrapped.copy(Bitmap.Config.ARGB_8888, false);
                buffer.close();
                if (copy == null) { retrySwapCapture(token); return; }
                swapCaptureFailures = 0;
                SwapInspector.inspect(copy, decision -> {
                    copy.recycle();
                    if (!swapping || token != swapToken) return;
                    if (decision.kind == SwapInspector.Kind.WAIT) {
                        swapStatus.setText("로딩 중 · 대기");
                        handler.postDelayed(() -> scanSwap(token), 400);
                    } else if (swapStage == 0 && decision.kind == SwapInspector.Kind.LINEUP && decision.tap != null) {
                        swapStage = 1;
                        swapStatus.setText("임팩트 카드 선택 → 교체 화면 확인");
                        tapSwap(decision.tap, token);
                    } else if (swapStage == 1 && decision.kind == SwapInspector.Kind.EXCHANGE && decision.tap != null) {
                        swapStage = 2;
                        swapStatus.setText("보관 선수 선택 → 교체 결과 확인");
                        tapSwap(decision.tap, token);
                    } else if (swapStage == 2 && decision.kind == SwapInspector.Kind.LINEUP) {
                        swapping = false;
                        swapStatus.setText("라인업 화면 복귀 · 교체 결과를 직접 확인하세요");
                    } else if (decision.kind == SwapInspector.Kind.UNKNOWN || decision.tap == null) {
                        swapPause(decision.reason + " · 직접 확인하세요");
                    } else handler.postDelayed(() -> scanSwap(token), 400);
                });
            }
        });
    }

    private void retrySwapCapture(int token) {
        if (!swapping || token != swapToken) return;
        swapCaptureFailures = Math.min(swapCaptureFailures + 1, 8);
        long delay = Math.min(500L * swapCaptureFailures, 4000L);
        if (swapStatus != null) swapStatus.setText("화면 캡처 실패 · " + (delay/1000f) + "초 후 재시도 (" + swapCaptureFailures + ")");
        handler.postDelayed(() -> scanSwap(token), delay);
    }

    private void tapSwap(android.graphics.Rect box, int token) {
        Path path = new Path();
        path.moveTo(box.centerX(), box.centerY());
        GestureDescription gesture = new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, 60)).build();
        if (!dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) {
                handler.postDelayed(() -> scanSwap(token), 350);
            }
            @Override public void onCancelled(GestureDescription g) { swapPause("터치 취소 · 직접 확인하세요"); }
        }, handler)) swapPause("터치를 실행하지 못했습니다");
    }

    private void swapPause(String message) {
        swapping = false;
        if (swapStatus != null) swapStatus.setText(message);
    }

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
        if(Build.VERSION.SDK_INT>=33) {
            android.accessibilityservice.AccessibilityServiceInfo info=getServiceInfo();
            if(info!=null) {
                info.flags |= android.accessibilityservice.AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR;
                setServiceInfo(info);
            }
        }
        windows = (WindowManager) getSystemService(WINDOW_SERVICE);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // Playback owns its schedule. Screen changes must not dispatch a second step.
    }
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
        android.graphics.Point realScreen = new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(realScreen);
        recordingScreenWidth = realScreen.x;
        recordingScreenHeight = realScreen.y;
        recordingStart = SystemClock.uptimeMillis();
        showCaptureOverlay();
    }

    public boolean isRecording() { return recording; }

    public void stopRecordingAndReturn() {
        if (!recording) { toast("현재 녹화 중이 아닙니다."); return; }
        recording = false;
        previewing = false;
        if (write()) toast("녹화를 저장했습니다. 목록에서 바로 실행할 수 있습니다.");
        else toast("녹화 저장에 실패했습니다.");
        recordingId = -1;
        recordPanel = null;
        recordStatus = null;
        removeOverlay();
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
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
        done.setText(replacing ? "교체 취소" : "저장하고 앱으로");
        done.setOnClickListener(v -> {
            if (replacing) { stop(); toast("교체를 취소했습니다."); return; }
            stopRecordingAndReturn();
        });
        FrameLayout.LayoutParams controls = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        controls.setMargins(0, 16, 16, 0);
        panel.addView(done, controls);
        show(panel, -1, -1, Gravity.TOP | Gravity.START);
        toast(replacing ? "한 동작을 그리면 해당 부분만 교체됩니다." : "손을 뗄 때마다 아래 앱에도 동작이 실행됩니다.");
    }

    public boolean play(long id, int times) {
        return playWithReview(id, times, -1, false);
    }

    public boolean playWithReview(long id, int times, int firstResetStep) {
        return playWithReview(id, times, firstResetStep, true);
    }

    private boolean playWithReview(long id, int times, int firstResetStep, boolean watchCards) {
        List<Stroke> selected = parse(RecordingStore.steps(this, id));
        if (selected.isEmpty()) { toast("이 녹화에는 실행할 동작이 없습니다."); return false; }
        if (firstResetStep >= selected.size()) { toast("확인 지점이 녹화 범위를 벗어났습니다."); return false; }
        stop();
        android.graphics.Point targetSize = new android.graphics.Point();
        windows.getDefaultDisplay().getRealSize(targetSize);
        playbackTargetWidth = targetSize.x; playbackTargetHeight = targetSize.y;
        int[] recordedSize=RecordingStore.screenSize(this,id);
        playbackSourceWidth=recordedSize[0]; playbackSourceHeight=recordedSize[1];
        // Older v1 JSON has no dimensions. Infer the original coordinate extent from its paths.
        for (Stroke stroke : selected) for (Point point : stroke.points) {
            playbackSourceWidth = Math.max(playbackSourceWidth, Math.round(point.x) + 1);
            playbackSourceHeight = Math.max(playbackSourceHeight, Math.round(point.y) + 1);
        }
        // Recorded coordinates may not touch the display edges. Use the known tablet capture size when available.
        if(recordedSize[0]<=0) playbackSourceWidth=Math.max(playbackSourceWidth,1920);
        if(recordedSize[1]<=0) playbackSourceHeight=Math.max(playbackSourceHeight,1152);
        playbackStrokes.addAll(selected);
        reviewAt = firstResetStep;
        reviewMode = watchCards;
        foundWantedCard = false;
        playbackRound = 0;
        playbackTimes = times;
        playing = true;
        int token = ++runToken;
        Button stop = new Button(this);
        stop.setText("■ 중지");
        stop.setOnClickListener(v -> stop());
        show(stop, -2, -2, Gravity.TOP | Gravity.START);
        handler.postDelayed(() -> scheduleStep(0, 0, times, token), 2000);
        return true;
    }

    private void scheduleStep(int index, int round, int times, int token) {
        if (!playing || token != runToken) return;
        Stroke next = playbackStrokes.get(index);
        // Keep the recorded idle time, including the lead-in on each loop.
        long wait = index == 0 ? Math.max(0, next.start) :
            Math.max(0, next.start - playbackStrokes.get(index - 1).start
                - playbackStrokes.get(index - 1).duration);
        handler.postDelayed(() -> attempt(index, round, times, token), wait);
    }

    private void attempt(int index, int round, int times, int token) {
        if (!playing || token != runToken) return;
        if (index == playbackStrokes.size()) {
            if (approvedRound == round) { stop(); toast("승인한 녹화 구간 실행 완료"); return; }
            if (times != -1 && round + 1 >= times) { stop(); toast("재생 완료"); return; }
            int nextRound = round == Integer.MAX_VALUE ? 1 : round + 1;
            scheduleStep(0, nextRound, times, token);
            return;
        }
        if (index == reviewAt && !reviewPending) {
            reviewPending = true;
            inspectBeforeReset(index, round, times, token);
            return;
        }
        if (reviewPending) return;
        Stroke s = playbackStrokes.get(index);
        if (reviewMode && isNetworkOrLoadingScreen()) {
            updateLiveCards(new ArrayList<>(), "로딩/네트워크 대기 중 · 화면이 바뀌면 재개");
            handler.postDelayed(() -> attempt(index, round, times, token), 300);
            return;
        }
        if (reviewMode && reviewAt < 0 && !foundWantedCard && !pollInFlight) pollForCards(index, round, times, token);
        GestureDescription gesture = toGesture(s);
        boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) {
                if (index + 1 == playbackStrokes.size())
                    attempt(index + 1, round, times, token);
                else if (reviewMode) handler.postDelayed(() -> attempt(index + 1, round, times, token), 120);
                else scheduleStep(index + 1, round, times, token);
            }
            @Override public void onCancelled(GestureDescription g) {
                // A real touch may cancel an accessibility gesture; retry this step.
                retryAfterInterruption(index, round, times, token);
            }
        }, handler);
        if (!accepted) retryAfterInterruption(index, round, times, token);
    }

    private int reviewIndexForWatch() { return reviewAt >= 0 ? reviewAt : 0; }

    private boolean isNetworkOrLoadingScreen() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            StringBuilder text = new StringBuilder();
            collectText(root, text);
            String s = text.toString().toLowerCase(java.util.Locale.ROOT);
        return s.contains("네트워크") || s.contains("network") || s.contains("로딩")
                || s.contains("loading") || s.contains("접속 중") || s.contains("데이터 수신")
            || s.contains("통신 중") || s.contains("잠시만") || s.contains("connecting")
            || s.contains("please wait");
        } finally { root.recycle(); }
    }

    private void collectText(AccessibilityNodeInfo node, StringBuilder out) {
        CharSequence text = node.getText();
        if (text != null) out.append(text).append(' ');
        CharSequence desc = node.getContentDescription();
        if (desc != null) out.append(desc).append(' ');
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) { collectText(child, out); child.recycle(); }
        }
    }

    private void pollForCards(int resumeIndex, int round, int times, int token) {
        if (!playing || token != runToken || foundWantedCard || pollInFlight) return;
        if (Build.VERSION.SDK_INT < 30) { stop(); toast("이 Android 버전은 화면 판독을 지원하지 않습니다."); return; }
        if (isNetworkOrLoadingScreen()) { updateLiveCards(new ArrayList<>(), "로딩/네트워크 대기 중 · 녹화 동작을 계속합니다"); return; }
        pollInFlight = true;
        int search = ++reviewSearchToken;
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult result) {
                pollInFlight = false;
                if (!playing || token != runToken || search != reviewSearchToken) { result.getHardwareBuffer().close(); return; }
                HardwareBuffer buffer = result.getHardwareBuffer();
                Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                Bitmap copy = wrapped == null ? null : wrapped.copy(Bitmap.Config.ARGB_8888, false);
                buffer.close();
                if (copy == null) { handler.postDelayed(() -> pollForCards(resumeIndex, round, times, token), 500); return; }
                CardInspector.inspect(copy, (cards, error) -> {
                    copy.recycle();
                    if (!playing || token != runToken || search != reviewSearchToken) return;
                    updateLiveCards(cards, error);
                    if (isStableCardResult(cards)) {
                        stopAtCardResult(cards, error, resumeIndex, round, token);
                        return;
                    }
                    if (containsWantedCard(cards)) {
                        stopAtCardResult(cards, error, resumeIndex, round, token);
                        return;
                    }
                });
            }
            @Override public void onFailure(int errorCode) {
                pollInFlight = false;
                if (playing && token == runToken && search == reviewSearchToken)
                    handler.postDelayed(() -> pollForCards(resumeIndex, round, times, token), 350);
            }
        });
    }

    private boolean containsWantedCard(List<CardInspector.Card> cards) {
        for (CardInspector.Card card : cards) if (card.isTarget()) return true;
        return false;
    }

    private boolean isStableCardResult(List<CardInspector.Card> cards) {
        if (cards.size() >= 2) return true;
        if (cards.size() != 1) return false;
        CardInspector.Card card = cards.get(0);
        return !card.name.contains("판독 불가") && !card.grade.contains("판독 불가");
    }

    private void updateLiveCards(List<CardInspector.Card> cards, String error) {
        StringBuilder text = new StringBuilder(error == null ? "카드 확인 중" : error);
        for (CardInspector.Card card : cards) text.append("\n").append(card.display());
        if (cards.isEmpty() && error == null) text.append("\n선수 결과 대기 중");
        if (liveCardStatus != null) { liveCardStatus.setText(text.toString()); return; }
        if (liveCardStatus == null) {
            liveCardStatus = new TextView(this);
            liveCardStatus.setTextColor(Color.WHITE);
            liveCardStatus.setTextSize(14);
            liveCardStatus.setPadding(12, 8, 12, 8);
            liveCardStatus.setBackgroundColor(0xDD102030);
            show(liveCardStatus, -2, -2, Gravity.TOP | Gravity.END);
        }
        liveCardStatus.setText(text.toString());
    }

    private void stopAtCardResult(List<CardInspector.Card> cards, String error, int nextIndex, int round, int token) {
        foundWantedCard = containsWantedCard(cards);
        playing = false;
        reviewPending = true;
        ++runToken;
        StringBuilder message = new StringBuilder();
        if (error != null) message.append(error).append('\n');
        if (cards.isEmpty()) message.append("결과 화면 판독이 불확실해 멈췄습니다.\n");
        for (CardInspector.Card card : cards) message.append("• ").append(card.display()).append('\n');
        message.append(foundWantedCard ? "조건 카드 발견 · 여기서 정지" : "결과 카드 판독 · 불필요하면 직접 리셋 승인하세요.");
        showReview(message.toString(), foundWantedCard, nextIndex, round, 1, runToken);
    }

    private void retryAfterInterruption(int index, int round, int times, int token) {
        if (!playing || token != runToken) return;
        handler.postDelayed(() -> attempt(index, round, times, token), 250);
    }

    private void inspectBeforeReset(int index, int round, int times, int token) {
        if (Build.VERSION.SDK_INT < 30) {
            showReview("이 기기에서는 자동 화면 판별을 지원하지 않습니다. 카드를 직접 확인하세요.", false,
                index, round, times, token);
            return;
        }
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult result) {
                HardwareBuffer buffer = result.getHardwareBuffer();
                Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                Bitmap copy = wrapped == null ? null : wrapped.copy(Bitmap.Config.ARGB_8888, false);
                buffer.close();
                if (copy == null) {
                    handler.postDelayed(() -> inspectBeforeReset(index, round, times, token), 700);
                    return;
                }
                CardInspector.inspect(copy, (cards, error) -> {
                    copy.recycle();
                    showCardReview(cards, error, index, round, times, token);
                });
            }
            @Override public void onFailure(int errorCode) {
                handler.postDelayed(() -> inspectBeforeReset(index, round, times, token), 700);
            }
        });
    }

    private void showCardReview(List<CardInspector.Card> cards, String error, int index, int round, int times, int token) {
        boolean found = false;
        boolean uncertain = error != null || cards.isEmpty();
        StringBuilder result = new StringBuilder();
        if (error != null) result.append(error).append('\n');
        if (cards.isEmpty()) result.append("선수 카드를 찾지 못했습니다.\n");
        for (CardInspector.Card card : cards) {
            result.append("• ").append(card.display()).append('\n');
            found |= card.isTarget();
            uncertain |= card.name.contains("판독 불가") || card.grade.contains("판독 불가");
        }
        if (found) result.append("조건 카드 발견 · 자동 재생 중지");
        else if (uncertain) result.append("판독이 불확실해 중지했습니다. 직접 확인하세요.");
        else result.append("조건 카드가 보이지 않습니다. 결과를 직접 확인하세요.");
        showReview(result.toString(), found || uncertain, index, round, times, token);
    }

    private void showReview(String message, boolean found, int index, int round, int times, int token) {
        boolean cardWatchStopped = reviewMode && !playing && reviewPending;
        if ((!playing || token != runToken || !reviewPending) && !cardWatchStopped) return;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(16, 12, 16, 12);
        panel.setBackgroundColor(0xEEFFFFFF);
        TextView info = new TextView(this);
        info.setTextColor(Color.BLACK);
        info.setTextSize(16);
        info.setText(message + "\n재생을 멈췄습니다. 화면의 카드 결과를 확인한 뒤 결정하세요.");
        panel.addView(info);
        Button keep = new Button(this);
        keep.setText("중지 · 계정 보존");
        keep.setOnClickListener(v -> stop());
        panel.addView(keep);
        if (!found && playing) {
            Button reset = new Button(this);
            reset.setText("카드 직접 확인 · 초기화 구간 선택");
            reset.setOnClickListener(v -> {
                if (!playing || token != runToken) return;
                info.setText("다음 녹화에 게임 초기화가 포함될 수 있습니다. 데이터와 구매 내역은 복구할 수 없습니다. 직접 확인했고 초기화를 원할 때만 아래를 다시 누르세요.");
                reset.setText("최종 승인 · 남은 녹화 1회 실행");
                reset.setOnClickListener(confirm -> {
                    if (!playing || token != runToken) return;
                    reviewPending = false;
                    approvedRound = round;
                    reviewAt = -1;
                    removeOverlay();
                    handler.postDelayed(() -> attempt(index, round, times, token), 400);
                });
            });
            panel.addView(reset);
        }
        show(panel, -1, -2, Gravity.TOP);
        if (found && foundWantedCard) toast("조건 카드 감지: 선수 등급과 OVR을 확인하세요.");
    }

    private GestureDescription toGesture(Stroke s) {
        Path path = new Path();
        Point first = s.points.get(0);
        path.moveTo(scaleX(first.x), scaleY(first.y));
        for (int i = 1; i < s.points.size(); i++) {
            Point p = s.points.get(i);
            path.lineTo(scaleX(p.x), scaleY(p.y));
        }
        long max = GestureDescription.getMaxGestureDuration();
        long duration = Math.max(1, Math.min(s.duration, max));
        return new GestureDescription.Builder()
            .addStroke(new GestureDescription.StrokeDescription(path, 0, duration)).build();
    }

    private float scaleX(float x) {
        return playbackSourceWidth > 0 ? x * playbackTargetWidth / (float) playbackSourceWidth : x;
    }
    private float scaleY(float y) {
        return playbackSourceHeight > 0 ? y * playbackTargetHeight / (float) playbackSourceHeight : y;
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

    public void stop() { if(pilot!=null) pilot.close(); pilot = null; ++pilotToken; pilotStatus = null; swapping = false; ++swapToken; swapStatus = null; recording = false; previewing = false; replacing = false; replaceId = -1; replaceIndex = -1; recordPanel = null; recordStatus = null; playing = false; reviewPending = false; reviewAt = -1; approvedRound = -1; reviewMode = false; liveCardStatus = null; pollInFlight = false; playbackStrokes.clear(); ++reviewSearchToken; ++runToken; removeOverlay(); }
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
        private boolean ignoreUntilUp;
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
            if (action == MotionEvent.ACTION_CANCEL) {
                current = null;
                ignoreUntilUp = false;
                clearInk();
                return true;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                // A single Stroke cannot represent two fingers. Ignore the whole
                // contact so a pointer switch cannot create a false diagonal line.
                current = null;
                ignoreUntilUp = true;
                clearInk();
                return true;
            }
            if (ignoreUntilUp) {
                if (action == MotionEvent.ACTION_UP) ignoreUntilUp = false;
                return true;
            }
            long now = SystemClock.uptimeMillis();
            float x = event.getRawX(), y = event.getRawY();
            if (action == MotionEvent.ACTION_DOWN) {
                line.reset();
                invalidate();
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
                            clearInk();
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
                    clearInk();
                }
                return true;
            }
            return true;
        }
        private void clearInk() { line.reset(); invalidate(); }
    }

    private boolean write() {
        JSONArray all = new JSONArray();
        try {
            for (Stroke s : strokes) {
                JSONObject item = new JSONObject().put("start", s.start).put("duration", s.duration);
                all.put(item.put("path", serializePath(s)));
            }
            return recordingId >= 0 && RecordingStore.saveSteps(this, recordingId, all,
                recordingScreenWidth, recordingScreenHeight);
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
