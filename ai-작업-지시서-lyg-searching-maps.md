# AI 작업 지시서: lyg-searching-maps

## 1. 프로젝트 개요 및 목표

* **저장소:** `LeeYGoo/lyg-searching-maps`
* **목표:** 실행 중인 게임의 지도 화면 위를 자동으로 탐색하며, 사용자가 입력한 키워드(닉네임 등)를 인식해 알려주는 **Android 단독 실행 앱(Kotlin)** 구현 및 유지보수
* **협업 원칙:** 사용자는 프로그래밍 지식이 없으므로, 기획과 실기기 검수를 담당하고 AI가 코드 작성·수정·오류 해결을 주도한다.

## 2. 기술 스택 및 역할 분리

1. **Android 단독 실행 앱 (최종 실사용 앱)**
   * 언어: Kotlin
   * 화면 캡처: `MediaProjection`
   * 문자 인식(OCR): Google `ML Kit` (Text Recognition)
   * 자동 조작(스와이프): `AccessibilityService`
   * 빌드 및 배포: GitHub Actions를 통한 APK 자동 빌드
2. **PC 인식률 검증 도구 (보조 / 필요 시 참조)**
   * Python, ADB, OpenCV, `rapidocr_onnxruntime` (`korean_PP-OCRv3_rec_infer.onnx`)
   * 용도: 앱에 반영하기 전 이름표 색상 범위(`HSV_LOWER`, `HSV_UPPER`) 추출 및 OCR 전처리 필터 검증

## 3. 권장 루트 폴더 구조

AI는 아래 폴더 트리를 기준으로 파일을 생성하거나 수정한다. 기존 구조를 임의로 변경해야 할 경우 반드시 먼저 사용자에게 설명하고 동의를 구한다.

```text
lyg-searching-maps/
├── .github/
│   └── workflows/
│       └── android-build.yml       # GitHub Actions APK 자동 빌드 설정
├── app/
│   ├── src/
│   │   └── main/
│   │       ├── java/com/leeygoo/searchingmaps/
│   │       │   ├── MainActivity.kt              # 키워드 입력, 시작/정지 UI, 권한 요청
│   │       │   ├── service/
│   │       │   │   ├── ScreenCaptureService.kt  # MediaProjection 기반 화면 캡처
│   │       │   │   ├── MapSearchService.kt      # 탐색 루프, 스와이프/종료 제어
│   │       │   │   └── AutoSwipeService.kt      # AccessibilityService 제스처 실행
│   │       │   ├── ocr/
│   │       │   │   ├── ImagePreprocessor.kt     # HSV 색상 필터링 및 노이즈 제거
│   │       │   │   └── OcrEngine.kt             # ML Kit 텍스트 인식 및 키워드 매칭
│   │       │   └── util/
│   │       │       ├── ImageSimilarity.kt       # 스와이프 전/후 화면 유사도 비교 (맵 끝 감지)
│   │       │       └── SearchNotification.kt    # 발견 알림 및 상태 표시
│   │       ├── res/
│   │       │   ├── layout/                      # 화면 XML (또는 Compose 사용 시 생략)
│   │       │   └── xml/
│   │       │       └── accessibility_service_config.xml
│   │       └── AndroidManifest.xml
│   └── build.gradle.kts
├── tools/                          # (선택) PC 인식률 검증용 Python 스크립트 보관
├── AI_INSTRUCTIONS.md              # 본 작업 지시서
├── build.gradle.kts
└── settings.gradle.kts
```

## 4. 필수 구현 기능 (MVP)

1. **기본 UI 및 입력 검증**
   * 검색할 키워드 입력창 (**최소 2글자 이상** 입력 시에만 탐색 시작 가능)
   * 탐색 **시작 / 정지** 버튼
   * 현재 탐색 상태(예: 권한 대기, 탐색 중, 맵 끝 도달, 키워드 발견) 및 발견 알림 표시
2. **권한 확인 및 예외 안내**
   * `MediaProjection`(화면 캡처) 및 `AccessibilityService`(접근성) 권한이 꺼져 있을 경우 앱이 튕기지 않도록 하고, 사용자가 설정 화면으로 이동할 수 있는 쉬운 안내 문구 표시
3. **이미지 전처리 및 OCR**
   * 게임 배경 장식·아이콘으로 인한 오인식을 줄이기 위해 이름표 색상 범위(`HSV_LOWER`, `HSV_UPPER`) 필터링 및 노이즈 제거 후 `ML Kit`으로 글자 인식
4. **자동 스와이프 및 종료 조건**
   * 지도를 좌우·상하로 순차 스와이프하며 탐색
   * 스와이프 전후 화면의 유사도가 임계치 이상(거의 동일)이면 **맵 끝**으로 판단하여 다음 행으로 이동하거나 전체 탐색을 자동 종료
   * 목표 키워드 발견 시 즉시 알림을 띄우고(설정된 규칙에 따라) 일시 정지 또는 계속 탐색

## 5. AI 작업 규칙 (필수 준수)

* **한 번에 하나씩 수정:** 전체 파일을 한꺼번에 갈아엎지 말고, 요청받은 기능 단위로 최소한만 수정한다.
* **전체 코드 제공 및 경로 명시:** 사용자가 파일을 직접 복사·붙여넣기하거나 업로드할 수 있도록, 수정된 파일의 **정확한 경로**와 **전체 내용**을 누락 없이 제공한다(일부 생략 주석 금지).
* **초보자 눈높이 설명:** 코드가 왜 바뀌었는지, GitHub에 올린 뒤 갤럭시 폰에서 무엇을 눌러 확인하면 되는지를 3\~5줄의 쉬운 한국어로 덧붙인다.
* **로그 기반 디버깅:** 오류 로그나 캡처 화면이 주어지면 추측하지 말고 해당 로그의 원인을 먼저 짚은 뒤 수정안을 제시한다.
* **보안 및 설정 보존:** `.github/workflows/android-build.yml`의 기존 빌드 환경이나 서명 설정, 정상 동작이 확인된 핵심 로직은 사용자의 요청 없이 임의로 삭제하지 않는다.

## 6. 요청 템플릿 (사용자가 AI에게 복사해 쓸 양식)

```text
[작업 지시]
- 참조 문서: AI_INSTRUCTIONS.md
- 현재 단계: (예: 1단계 권한 확인 / 2단계 화면 캡처 / 3단계 OCR 전처리 / 4단계 자동 스와이프)
- 요청 사항: (원하는 기능 1가지를 구체적으로 작성)
- 오류/증상 (있을 경우): (몇 번째 스와이프에서 멈추는지, 화면 캡처 또는 로그 마지막 5~10줄 붙여넣기)
```