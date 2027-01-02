# 🛵 라이더 듀얼 스위치 (Rider Dual Switch)

배달 운전 중 **버튼 딱 2개**로 `배민커넥트 ↔ 카카오맵`, `쿠팡이츠 ↔ 카카오내비`를 최근 앱 화면 없이 0.1초 만에 번갈아 전환하는 안드로이드 플로팅 오버레이 앱입니다.

- 패키지명: `com.rider.dualswitch`
- 앱 이름: `라이더 듀얼 스위치`
- `versionCode` 1 · `versionName` "1.0.0" · `minSdk` 26 · `targetSdk` 34
- 광고 없음 · `INTERNET` 권한 없음(완전 오프라인) · `AccessibilityService`(화면 읽기/자동 클릭/자동 수락) 없음

---

## 1. 핵심 기능

### ① 버튼 2개 플로팅 오버레이 (`SYSTEM_ALERT_WINDOW`)
- 화면에 반투명한 둥근 버튼 2개가 세로로 붙어 떠 있습니다.
- **버튼 1 기본 짝**: `배민커넥트` ↔ `카카오맵`
- **버튼 2 기본 짝**: `쿠팡이츠` ↔ `카카오내비`
- **탭할 때마다** 짝인 두 앱을 `A → B → A → B` 번갈아 실행합니다.
- 버튼에는 **지금 누르면 열릴 '다음 앱'의 실제 설치 아이콘**이 표시됩니다. (우상단 작은 색 점 배지: 1번 = 형광 민트, 2번 = 시안/블루)
- **드래그**로 두 버튼을 자유롭게 이동할 수 있고, 위치는 자동 저장됩니다.
- **길게 누르기**로 설정 화면이 열립니다.
- **설치 앱 자동 탐색**: 대표 패키지명 후보 + `PackageManager` 앱 라벨 검색으로 실제 설치된 앱을 찾아 자동 매칭합니다.
  - 배민커넥트 후보: `com.woowa.baeminconnect`, `com.woowahan.rider`, `com.sampleapp` + 라벨 `배민커넥트`
  - 카카오맵: `net.daum.android.map` + 라벨 `카카오맵`
  - 쿠팡이츠: `com.coupang.mobile.eats.courier`, `com.coupang.mobile.eats.delivery`, `com.coupang.mobile.eats` + 라벨 `쿠팡이츠 배달파트너` → `쿠팡이츠`
  - 카카오내비: `com.locnall.KimGiSa` + 라벨 `카카오내비`
  - 미설치 앱을 누르면 크래시 없이 "○○ 앱이 설치되어 있지 않아요" 토스트가 뜹니다.
- 설정 화면에서 짝 1·2의 A/B를 설치된 앱 목록(실제 아이콘)에서 자유롭게 교체할 수 있습니다. ("자동 탐색"으로 되돌리기도 가능)

### ② 알림 감지 자동 리셋 + "눈에 확 띄게 반짝반짝" (`NotificationListenerService`)
버튼 1의 첫 번째 앱(`배민커넥트`) 또는 버튼 2의 첫 번째 앱(`쿠팡이츠`)에서 **새 알림**이 오면:
1. 해당 버튼의 다음 전환 대상을 **즉시 배달 앱(A)으로 리셋** → 1번만 누르면 무조건 새 주문 확인.
2. **초고시인성 반짝임**:
   - 평소 투명도를 무시하고 **불투명도 100%로 즉시 상승**
   - 두꺼운 네온 외곽 링 + 화이트 글로우가 **약 280ms 간격**으로 빠르게 깜빡임
   - **1.0 ↔ 1.20** 펄스(커졌다 작아졌다) 애니메이션
   - 버튼 1(배민): 형광 민트 `#00F5D4` ↔ 네온 옐로우 `#FFFF00` (+ 화이트 핫 림)
   - 버튼 2(쿠팡): 시안/블루 `#00B0FF` ↔ 오렌지 `#FF9800` (+ 화이트 핫 림)
3. 짧은 진동 패턴 (ON/OFF 스위치, 기본 ON)
4. **해당 버튼을 탭하면 즉시 반짝임 종료** + 그 탭으로 배달 앱이 열립니다.
   - 설정에서 자동 중지 시간을 `10초 / 30초 / 탭할 때까지` 중에서 선택할 수 있습니다. (기본 `30초`)
- 상시 표시(포그라운드 서비스 등 `FLAG_ONGOING_EVENT`) 알림과 제목·본문이 모두 빈 알림은 새 주문 알림이 아니므로 무시합니다.
- **약관 안전**: 알림 접근 권한은 **패키지명 감지에만** 사용합니다. 알림 본문을 저장·전송하지 않고, 화면 읽기·자동 클릭·자동 수락도 전혀 없습니다.

### ③ 설정 화면 (`MainActivity`)
- 큰 **`오버레이 켜기 / 끄기`** 마스터 스위치
- **권한 상태 카드 3개** (탭하면 해당 설정으로 이동): `다른 앱 위에 표시`, `알림 접근 권한`, `배터리 최적화 제외`
- **짝 1 / 짝 2 앱 선택기** (설치된 앱 목록 + 실제 아이콘, 탭해서 교체)
- **버튼 크기** 슬라이더 (44 ~ 104 dp, 기본 72 dp)
- **평소 투명도** 슬라이더 (20% ~ 100%, 기본 80%)
- **반짝임 유지 시간** (`10초 / 30초 / 탭할 때까지`)
- **진동** ON/OFF 스위치
- **반짝임 테스트** 버튼 2개 (`1번 반짝임 테스트`, `2번 반짝임 테스트`) — 실제 알림 없이 바로 반짝임 확인

---

## 2. 권한 안내

| 권한 | 용도 |
| --- | --- |
| `SYSTEM_ALERT_WINDOW` | 다른 앱 위에 플로팅 버튼 2개 표시 |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | 오버레이 상시 유지용 포그라운드 서비스 |
| `POST_NOTIFICATIONS` | Android 13+ 포그라운드 알림 표시 |
| `VIBRATE` | 반짝임 시 짧은 진동 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 배터리 최적화 제외 요청 |
| `QUERY_ALL_PACKAGES` | 설치된 배달/지도 앱 탐색·아이콘 표시 |

**선언하지 않은 것**: `INTERNET`(완전 오프라인, 광고 0개), `ACCESSIBILITY_SERVICE`(화면 읽기·자동 클릭 없음), `RECEIVE_SMS`, 위치, 연락처 등.

---

## 3. 설치 및 첫 실행 순서 (실기기)

1. `rider-dual-switch-debug.apk` 설치 (출처를 알 수 없는 앱 설치 허용 필요).
2. 앱을 열고 **`다른 앱 위에 표시`** 카드를 탭 → 권한 허용.
3. **`알림 접근 권한`** 카드를 탭 → 목록에서 `라이더 듀얼 스위치` 선택 → "허용" 토글 ON.
   - Android 13+에서는 "제한된 설정" 경고가 보일 수 있음 → "허용" 선택.
4. **`배터리 최적화 제외`** 카드를 탭 → 허용(일부 제조사는 별도 배터리 설정이 필요할 수 있음).
5. 설정 화면에서 짝 1·2의 A/B 앱이 실제 설치된 앱으로 맞는지 확인 (틀리면 카드를 탭해 교체).
6. 큰 **`▶ 오버레이 켜기`** 버튼을 탭 → Android 13+ 알림 권한 요청이 뜨면 허용.
7. 화면 가장자리에 버튼 2개가 뜨면 완료.
8. **`반짝임 테스트`** 버튼으로 1번/2번 반짝임을 먼저 확인해 보세요.

---

## 4. 빌드 (GitHub Actions)

기존 저장소 `bboy8016-spec/-torres-ai`의 `.github/workflows/build-apk.yml`을 내용 변경 없이 그대로 재사용합니다. `rider-dual-switch` 전용 격리 브랜치에서 수동 실행(`workflow_dispatch`)으로 빌드합니다.

- 수동 실행: `gh workflow run build-apk.yml --ref rider-dual-switch`
- 아티팩트 이름은 기존 워크플로 그대로 `torres-voice-ai-debug-apk` → 내려받아 `rider-dual-switch-debug.apk`로 저장
- 빌드 산출물 경로: `app/build/outputs/apk/debug/app-debug.apk`

---

## 5. 소스 구조

```
rider-dual-switch/
├─ .github/workflows/build-apk.yml   # 기존 워크플로 구조 재사용
├─ app/build.gradle.kts              # com.rider.dualswitch, minSdk 26 / targetSdk 34
├─ app/src/main/AndroidManifest.xml
└─ app/src/main/java/com/rider/dualswitch/
   ├─ MainActivity.kt                # 설정 화면 (권한 카드·앱 선택기·슬라이더·테스트)
   ├─ OverlayService.kt              # 포그라운드 서비스 + WindowManager 오버레이 + 전환 로직
   ├─ SwitchButtonView.kt            # 커스텀 버튼 (아이콘/배지/반짝임 애니메이션)
   ├─ RideNotificationListener.kt    # NotificationListenerService (패키지명 감지만)
   ├─ AppDiscovery.kt                # 설치 앱 자동 탐색·아이콘 로드
   └─ Prefs.kt                       # 로컬 SharedPreferences 설정
```

---

## 6. 실기기에서만 확인해야 하는 사항

- **실제 폰에 설치된 배민커넥트·쿠팡이츠 배달파트너 앱의 패키지명**이 후보 목록과 라벨 검색으로 자동 매칭되는지 (매칭 실패 시 설정 화면에서 앱 목록을 눌러 직접 선택하면 바로 사용 가능)
- 배민커넥트/쿠팡이츠가 **새 주문 알림**을 보낼 때 `FLAG_ONGOING_EVENT`가 아닌 일반 알림으로 오는지 (상시 알림 업데이트는 의도적으로 무시함)
- Android 13+ **알림 접근 권한(Notification access)** 허용 절차 및 제조사별 배터리 최적화(삼성/샤오미 등) 후 백그라운드 유지
- 차량/야간 운전 중 **반짝임 시인성** (평소 투명도·버튼 크기·반짝임 유지 시간을 설정에서 조절)
- 오버레이 버튼 탭 시 `SYSTEM_ALERT_WINDOW` 예외로 배경에서도 앱이 즉시 전면 전환되는지
- 길게 누르기 설정 진입, 드래그 위치 저장이 기기 회전/재부팅 후에도 자연스러운지
