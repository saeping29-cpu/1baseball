# 오토모션

## 빠른 리세 카드 판독 (Android 11 이상)

앱에서 **녹화 시작**을 누르고 대상 게임을 조작하세요. 각 손가락 동작은 저장되고, 녹화창의 **저장하고 앱으로** 또는 앱의 녹화 종료 버튼으로 끝내면 저장된 녹화 목록에 나타납니다. 기존 녹화 JSON도 가져올 수 있습니다. **▶ 빠른 리세 · 카드 자동판독**을 선택하면 확인 탭은 녹화한 간격대로 진행하고 결과 화면을 검사합니다. 결과 카드가 나타나면 오버레이에 선수 이름·등급·OVR을 표시합니다. OVR **76 이상**인 시그니처 또는 초록 등급이면 멈춥니다. 판독이 불확실해도 자동 초기화하지 않고 결과 화면에서 멈춥니다.

카드가 조건에 맞지 않을 때에만 사용자가 **카드 직접 확인 · 초기화 구간 선택**과 **최종 승인 · 남은 녹화 1회 실행**을 차례로 누를 수 있습니다. 이때 남은 녹화에 초기화 입력 및 최종 확인이 포함되어 있다면 실제 게임 데이터가 삭제될 수 있습니다. 자동 승인이나 자동 초기화는 없습니다. 처음 동작 번호를 잘못 지정하면 결과 화면 이전에 멈추거나 이후 동작이 시작될 수 있으므로 녹화 목록과 게임 화면을 맞춰 지정해야 합니다. 화면 인식은 카드 영역에서 이름, 등급 단어, OVR 숫자를 OCR로 묶으려 시도합니다. 실제 카드 화면에 맞춘 검증은 아직 없어 판독 내용은 직접 대조해야 합니다. 고정 녹화 재생은 네트워크 지연 등으로 화면이 달라지면 다른 곳을 누를 수 있습니다.

이 버전은 기존 앱과 별도로 설치됩니다. 기존 앱에서 녹화를 JSON으로 추출하고 이 앱의 **녹화 JSON 파일 가져오기**로 불러오세요. 기존 앱의 내부 녹화는 자동 이전되지 않습니다.

화면에 손가락으로 그린 탭·드래그·스와이프를 기록한 뒤 다른 앱 위에 반복 재생하는 안드로이드 앱입니다. Android 8.0(API 26) 이상에서 동작하도록 작성했습니다.

## 사용법

1. Android Studio에서 이 폴더를 열고 Gradle 동기화 후 `app`을 실행합니다.
2. 앱의 **접근성 서비스 켜기**를 눌러 **오토모션 터치 재생**을 허용합니다.
3. **화면 위에서 동작 녹화**를 누르고 4초 안에 조작할 앱을 엽니다.
4. 투명한 입력 화면 위에 탭하거나 원하는 선을 그립니다. 손을 뗄 때마다 현재 녹화가 기기 내부에 자동 저장됩니다. **저장·종료**로 마칩니다. 새 녹화를 누르면 이전 녹화와 합쳐지지 않고 별도의 항목이 생깁니다.
5. 오토모션을 다시 열어 **저장된 녹화** 목록에서 실행할 항목의 **▶ 이 녹화 실행**을 누릅니다. 반복 횟수(1~100) 또는 **무한 반복**을 선택할 수 있습니다. 좌상단 **■ 중지**로 후속 동작을 멈춥니다.
6. 항목별 **녹화 추출 (JSON 파일)**을 누르면 태블릿에서 저장 위치를 선택할 수 있습니다. **동작 목록 보기 · 교체**에서 특정 탭·드래그 한 개를 고르고 대상 화면 위에 새 동작을 한 번 그리면 그 부분만 교체됩니다. 뒤에 있는 동작은 시간 차이를 유지하도록 이동하며, 교체 전 녹화는 별도 백업 항목으로 보관됩니다.
7. 이 앱에서 추출한 JSON은 **녹화 JSON 파일 가져오기**로 별도 항목으로 되돌릴 수 있습니다. 다른 시험 앱의 내부 녹화는 이 앱이 직접 읽을 수 없습니다.

`.github/workflows/android.yml`로 GitHub Actions에서 Debug APK를 빌드해 다운로드할 수도 있습니다. APK는 디버그용이며 외부 배포용 서명은 포함하지 않습니다.

## 동작 범위

- 손가락을 움직이는 동안에는 녹화 화면이 터치를 받아 아래 앱에 실시간으로 전달되지 않습니다. 손을 떼고 약 0.12초 뒤 기록한 동작을 실행하여 앱의 변화를 확인할 수 있습니다. 게임처럼 손가락을 누른 채 즉시 반응해야 하는 조작은 이 방식으로 테스트할 수 없습니다.
- 녹화 중 파란 선은 현재 손가락 움직임만 잠시 보여주며 손을 떼면 지워집니다. 두 손가락이 동시에 닿으면 해당 입력은 저장하지 않아 잘못된 연결선이 생기지 않도록 합니다.
- 좌표는 화면의 절대 픽셀 좌표입니다. 녹화와 재생 시 화면 방향·해상도·앱 배치를 똑같이 유지하세요.
- 순서와 동작 사이의 대기 시간, 드래그 전체 시간은 기록합니다. 드래그의 중간 이동 속도는 안드로이드가 경로를 보간하므로 손의 순간 속도까지 완전히 복제하지는 않습니다.
- 한 번의 긴 터치는 기기의 `GestureDescription` 최대 시간 이내여야 합니다. 동작 최대 200개, 대기 시간은 30초까지 보존합니다.
- 중지는 이후 동작을 막습니다. 이미 전송된 한 번의 터치는 끝날 수 있습니다. 접근성 서비스가 꺼지면 재생할 수 없습니다.
- 일반 재생은 화면 확인 없이 녹화된 대기 시간과 동작을 따라갑니다. 빠른 리세 재생은 녹화 탭을 바로 이어가며 OCR로 이름, 등급, OVR을 확인합니다. 로딩/네트워크 판별은 접근성 트리에 글자가 노출되는 경우에만 동작합니다. 게임이 해당 문구를 이미지로만 표시하면 감지하지 못할 수 있습니다. 그래도 녹화한 확인 탭은 실행되므로 실제 플레이에서 점검해야 합니다.
- 재생 중 사용자의 화면 터치로 자동 터치가 취소되거나 일시적으로 거부되면, 재생을 종료하지 않고 0.25초 뒤 같은 동작을 다시 시도합니다. 손가락이 계속 눌린 상태라면 재시도가 반복될 수 있습니다.
- 녹화 데이터는 기기 앱 내부 저장소에 저장합니다. 카드 확인 재생은 확인 지점에서 화면을 기기 안에서 캡처해 OCR 처리하며 외부로 전송하지 않습니다.


## Visual lineup swap prototype

The new lineup swap button uses Android accessibility screenshots and Korean OCR. It looks for the lineup headings, locates one green card, opens the exchange view, and selects one stored card. It pauses on uncertain detection and does not execute a reset. The exchange confirmation and full reroll route remain unsupported. Device validation is required before relying on this flow.


## Screen driven pilot (experimental)

The new automatic button captures the game screen and chooses actions from Korean OCR. Loading waits. The result reveal reads the prominent OVR twice and stops to preserve the account for OVR 76 or above; low OVR permits a reset path. Unknown screens, ambiguous exchange candidates, and combination materials pause. No claim of end-to-end unattended operation or a three-minute cycle is made until device trials cover every state.


## Experimental reroll route

Adds context based free scout, lineup exchange, three low OVR combination materials, result OVR verification, conditional reset, and team selection. Unknown or ambiguous screens pause. Pixel/OCR behavior and three minute duration have not been validated on a physical device. A low OVR result is a prerequisite before reset confirmation.


## Overlay OCR fix

The status overlay is excluded from game OCR on landscape screens. The introduction skip action is recognized by its button label. This addresses the reported permanent loading wait on the first tutorial screen.


## Team select fix

Recognizes the TEAM SELECT heading and taps the bottom Select button once, then waits for the next screen.


## Screen rule expansion

Adds text driven handling for team confirmation, tutorial skip, attendance rewards, and Impact selection. Actions require screen context and visible button text. Physical-device validation is still needed across layouts and OCR.


## Target reroll rules

Recognizes the user supplied player and trait pairs and requires OVR 76 or higher. Unknown screens are retried instead of transitioning to a permanent stopped state. OVR reading and Korean trait OCR still require device validation; account reset confirmations remain the game's own flow.


## Touch coordinate fix

Scales OCR screenshot coordinates to physical display coordinates before dispatching accessibility gestures, and shows attempted touch coordinates in the overlay. Verify touch behavior on the target tablet.


## Recording JSON coordinate mapping

New recordings store physical display width and height alongside touch paths. Playback scales each path using the stored JSON dimensions to the current display size, preserving aspect ratio independently on each axis. Imported legacy JSON without dimensions uses a conservative inferred baseline; its actual original dimensions cannot be recovered from v1 files.

## Screenshot-guided reroll flow update

The screen pilot now skips the attendance claim, enters the premium scout, scrolls through its list, and then follows the existing draw and card-review route. It uses centered touch points for the supplied team-confirmation and tutorial-skip dialogs, retries a tap once if the tapped screen area changes by less than 3%, and can close a visible X on batter or pitcher lineup screens. The flow still needs validation on the Lenovo tablet; OCR may miss button labels or the X, and the retry is only a visual change check, not proof that the game accepted the action.

## Target Impact cards

The stop list includes the configured player and trait pairs, now including Hurado with Fall Specialist. A card is accepted only when both the player name and trait are read; OVR must be at least 76, except Oh Seung-hwan with Summer Specialist, which qualifies at OVR 75. OCR uncertainty keeps the pilot from treating a card as a confirmed target.

## Named lineup, capture retry, and combination order

The screen pilot keeps screenshot capture enabled and retries temporary capture failures with a bounded delay instead of stopping immediately. The starting lineup selection requires OCR to recognize Oh Myeong-jin for the batter and Kim Taek-yeon for the pitcher. Combination materials are selected Impact first, then two ordinary cards, and the protection ticket confirmation is retained. OCR or layout detection still needs checking on the tablet before relying on unattended actions.
