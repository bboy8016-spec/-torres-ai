# 토레스 공간감 사운드 (com.mstick4.spacetuner)

엠스틱 4(Android 13, 가로 큰 화면)에서 YouTube Music을 들을 때 Android 내장 `AudioEffect`로
공간감·저음·리버브·EQ를 더해 주는 앱입니다. 차량 외부 DSP 세팅에는 접근하지 않으며,
DSP 장착 차량에서도 울림·클리핑이 적은 **`DSP 호환 (미세 공간감)`** 프리셋을 기본값으로 포함합니다.
광고·유료 SDK·외부 API 키·인터넷 권한이 전혀 없는 완전 오프라인·무료 앱입니다.

## 기능

- **마스터 ON / OFF** 큰 버튼
- **클리핑(소리 찢어짐) 방지 장치**
  - `클리핑 방지 리미터` 토글 (기본 ON): Android 9(API 28)+ `DynamicsProcessing` 리미터를 세션에 붙임 — 문턱 `-1.8dB`, 비율 `20:1`, 어택 1ms, 릴리즈 60ms, 후처리 게인 0dB(보수적).
    기기 펌웨어가 미지원이거나 API 28 미만이면 예외를 catch해 크래시 없이 우회하고, 화면의 이펙트 상태 줄에 `미지원/오류 → 리미터 없이 우회`로 표시합니다.
  - 슬라이더 실제 적용 상한: 공간감(Virtualizer) 최대 **80%**, 저음(BassBoost) 최대 **75%** — 슬라이더를 100%로 올려도 실제로는 상한까지만 적용됩니다.
  - 모든 프리셋 EQ는 전체 헤드룸을 남기도록 저역 감쇠·제한된 부스트(최대 +2.0dB, 대부분 1.5dB 이내)로 조정했습니다.
- **프리셋 5종** (누르면 바로 적용)
  1. `순정 (OFF)` — 모든 이펙트 우회
  2. `DSP 호환 (미세 공간감)` — 기본값. 약한 Virtualizer(22%), 아주 낮은 BassBoost(7%), 리버브 없음, 헤드룸을 남긴 부드러운 EQ
  3. `공간감 콘서트` — 넓은 Virtualizer(78%), 미디엄 홀 리버브, 자연스러운 EQ
  4. `묵직한 저음` — 강한 BassBoost(72%), 저역대 강조 EQ, 약한 Virtualizer
  5. `보컬 또렷` — 중고음·보컬 강조 EQ, 리버브 없음, 약한 Virtualizer
- **개별 조절**
  - 공간감(Virtualizer) 슬라이더 (0~100%)
  - 저음(BassBoost) 슬라이더 (0~100%)
  - 리버브 선택 버튼 7종 (없음/스몰룸/미디엄룸/라지룸/미디엄홀/대형홀/플레이트)
  - EQ 밴드 슬라이더 — 기기가 보고하는 밴드 수·중심 주파수·레벨 범위에 자동 대응 (0.5dB 단위)
  - `설정 초기화` — DSP 호환 기본값으로 복원
- **세션 연결 전략**
  - `OPEN_AUDIO_EFFECT_CONTROL_SESSION` / `CLOSE_AUDIO_EFFECT_CONTROL_SESSION` 브로드캐스트로
    재생 앱(YouTube Music 등)의 오디오 세션 ID를 자동 감지해 연결 (매니페스트 리시버 + 동적 리시버)
  - `전역 출력 믹스 (세션 0) 사용` 스위치로 전역 믹스 폴백/전환
  - 화면에 실시간 연결 상태 표시: 활성 세션 패키지명·ID, 연결 대상 세션, 모드, 프리셋,
    이펙트별 지원/적용 강도/오류 메시지 (`UnsupportedOperationException`·`RuntimeException` 등 모두 catch)
- **엠스틱 부팅 시 자동 시작** 토글 — `RECEIVE_BOOT_COMPLETED` + `BootReceiver` → 켜져 있으면 부팅 완료 시 서비스 자동 시작
- **백그라운드 상시 실행** 토글 — 포그라운드 서비스(`foregroundServiceType="mediaPlayback"`, `START_STICKY`),
  조용한 상단 알림에 `이펙트 ON/OFF` 토글 버튼 포함
- **배터리 최적화 제외** 바로가기 버튼 + 현재 제외 여부 표시
- Android 13+ 알림 런타임 권한 요청

## 빌드 (GitHub Actions)

- 저장소: `bboy8016-spec/-torres-ai`, 격리 브랜치 `sound-tuner`
- 워크플로: `.github/workflows/build-apk.yml` (기존 워크플로 그대로, `workflow_dispatch`로 수동 실행)
- 산출물: `app/build/outputs/apk/debug/app-debug.apk` → `downloads/torres-space-sound-debug.apk`

## 실기기에서만 확인 가능한 항목

- 엠스틱 4 펌웨어의 `AudioEffect`(Virtualizer/BassBoost/PresetReverb/Equalizer) 실제 지원 여부
- YouTube Music의 세션 열기 브로드캐스트 감지 및 세션 부착 동작 (기기에 따라 전역 믹스 세션 0 필요)
- 부팅 완료 시 자동 시작 및 배터리 최적화 제외 후 상시 유지 여부
