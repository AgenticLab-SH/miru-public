# 미루 · 나의 비서 (Android)

미루는 기상 → 오늘 일정 → 집중과 목표 완료를 이어 주는 Android 앱입니다. **AICC → 내 앱 → 미루**에서 설치하거나 업데이트할 수 있습니다. [최신 배포와 폰 검수](CODEX_NEXT.md) · [디자인 기준](DESIGN.md) · [제품 명세](PRODUCT.md)

**알람 → 주간 기상 기록**에서 Android가 전달한 알람, 사용자가 종료한 알람과 최근 실제 일출 조명 결과를 확인합니다.

상태(2026-11-23 KST) · 삼성 휴대폰에 제자리 설치해 GPT 일정 적용·실행 취소, 일정 알림, ICS 가져오기·내보내기, 집중 타이머, 루틴 완료 원형 표시와 로컬 도전을 확인했다. [빌드·설치·검수 근거](CODEX_NEXT.md#11월-23일-밤--제품-개발과-실기기-검수)

2026-11-25 KST · **미루 · 나의 비서** 0.1.2(3)을 같은 삼성 휴대폰에 무선으로 업데이트했다. GPT 일정의 다음 빈 시간 제안과 전화 알림 감지를 담았다. 실제 WiZ에서 45초 일출과 꺼짐 복구, 잠금 화면에서 예약 알람 표시·반복 진동 기록·강제 중지를 확인했다. [기상 검수](CODEX_NEXT.md#11월-25일-밤--실기기-페이드와-중요-알람) · [최신 설치와 GPT 일정](CODEX_NEXT.md#11월-25일-밤--gpt-일정의-다음-빈-시간)

2026-11-26 KST · 0.1.3(4)을 무선 업데이트했다. 주간 일정의 앞뒤 주 이동, 캘린더 가져오기·내보내기 통합, 일정 알림에서 상세 바로 열기를 추가했다. [버튼 점검과 설치](CODEX_NEXT.md#11월-26일--버튼-점검과-일정-흐름-통합)

2026-11-26 21:51 KST · 기존 일정·루틴·기상·연락 설정을 백업한 뒤 반복 묶음 편집이 들어간 0.1.4(5)를 무선으로 제자리 설치했다. [백업·설치 확인과 남은 UI 검수](CODEX_NEXT.md#반복-일정의-묶음-편집과-회차별-예외)

## 미루 · 나의 비서

**미루**는 ‘미라클 루틴’이자 ‘미루지 말자’다. 기상부터 하루 계획, 집중과 실행, 회고와 다음 계획까지 이어간다. Android 제품 정본은 이 저장소다. 기존 원형 시간표·시간순 목록·WiZ 일출·소리 알람과 로컬 루틴 보존을 출발점으로 삼는다. 휴대폰 홈과 앱 목록에서 **미루**로 찾을 수 있다.

[제품 명세](PRODUCT.md)에서 11개 요구와 실사용 완료 기준을 관리한다. [개발 지침](AGENTS.md)은 알림 등급·일정 변경·실기기 검수의 작업 기준을, [CODEX_NEXT.md](CODEX_NEXT.md#12월-1일--기상과-하루-계획-다음-개발)는 설치 근거와 다음 작업을 담는다. 프로젝트 계획은 Notion의 미루 · 나의 비서에서도 볼 수 있다.

| 순서 | 사용 흐름 | 완료 기준 |
| --- | --- | --- |
| 1. 오늘 계획과 실행 | 원형으로 하루를 훑고, 리스트로 순서를 확인하고, 상세에서 시간·세부 체크리스트·반복·알림을 편집한다. 주간 보기와 고정 일정·옮길 수 있는 일을 구분한다. | 세 화면에서 같은 일정이 갱신된다. 겹침·자정·시간대·반복 예외가 일관되고, 지연 시 고정 일정은 그대로 두고 새 시간표를 제안한다. 적용·취소·되돌리기·재실행 후 저장과 기존 기상/조명 동작을 확인한다. |
| 2. 캘린더와 GPT | 선택한 외부 캘린더의 일정을 읽어 오고, 사용자가 고른 항목을 캘린더에 내보낸다. GPT 또는 미루에 자연어 요청을 넣어 일정·루틴 초안을 받고 변경 미리보기에서 확정한다. | 먼저 ICS 가져오기·내보내기를 왕복한다. 직접 연동은 연동 대상별 읽기·쓰기 권한을 나누고, 외부 ID로 중복을 막으며 일정 충돌·변경·권한 철회를 처리한다. GPT 연결이 끊겨도 수동 편집은 가능하다. 같은 초안을 두 번 확정해도 일정은 한 번만 생긴다. |
| 3. 습관과 자기 개선 | 루틴 완료 때 원형이 차오르는 애니메이션과 햅틱으로 성취를 보여 준다. 집중 타이머, 주간 목표·성공률·시간을 보고 개인 기록에 맞춘 다음 주 변경을 제안한다. | 완료·취소·재실행 후 집계가 일치하고, 애니메이션 감소 설정과 무음 선택이 작동한다. 휴식일과 놓친 날 뒤의 복귀도 보여 준다. 사용자가 제안을 편집·수락할 수 있다. |
| 4. 함께 하기 | 열정품은 타이머의 집중 그룹과 듀오링고의 짧은 목표·리그를 참고해 같은 습관끼리 주간 도전을 한다. | 참가·공개 여부를 선택하고 탈퇴할 수 있다. 동의한 별명과 집계 점수만 공유한다. 일정 제목·세부 내용·위치·정확한 생활 시각은 공유하지 않는다. 혼자 쓰는 흐름은 계정·그룹 없이 작동한다. |

**캘린더 서클 통합.** 중앙에서 확인한 폰의 캘린더 서클은 `com.cc.alarm` 0.1.0(1)이다. [원본 저장소](../../web/apps/calendar-circle/README.md)의 로컬 디버그 APK도 이 ID와 버전이며, 설치본과 로컬 APK의 바이너리 동일성은 미확인이다. Time Manager Jarvis는 같은 제품의 옛 웹 이름이다. 서클 Android의 날짜별 일간·주간·빠른 입력·타이머/통계와 웹의 고정/유연 일정 재배치 미리보기·되돌리기·백업을 참고한다. 미루의 화면과 기상·조명 흐름을 제품 기준으로 삼고, 옛 UI·자격증명·결제/건강 스텁은 이식 범위에서 제외한다. [기능 감사](../../web/apps/calendar-circle/docs/PRODUCT_VISION_CIRCULAR_TIME_OS.md#02-android-현재-기능--소스-있음과-실사용-완료는-별개)

**데이터 이전과 종료.** Android의 날짜별 Drift DB는 전체 SQLite 사본, 웹 기기/D1의 날짜 없는 일정·템플릿은 기존 JSON 백업을 후보 입력으로 삼는다. Android의 기존 JSON 서비스는 일부 데이터를 빠뜨리므로 전체 백업으로 사용할 수 없다. 원본별 백업과 출처 확인 → 미루 미리보기에서 선택·중복/충돌 검토 → 날짜·시간대·반복·목표·완료 기록 대조 → 가져온 자료 재열기 → 격리된 복구 시험 순으로 진행한다. 웹 일정은 사용자가 날짜를 지정할 때 일정으로 펼친다. 가져오기만으로 알림이나 기상·조명 예약을 등록하지 않는다. 기존 앱·웹 진입 정리는 위 검증이 끝난 뒤 다룬다. 현재까지 실제 사용자 사본 확보·이전은 미확인이다. 폰의 오늘 화면에 일정이 없어도 다른 날짜와 받은편지함의 할 일은 남아 있을 수 있다.

[다음 구현 단위·이전 판단·실기기 검증](CODEX_NEXT.md).

## 미루 디자인과 기능 인수

- 최초 디자인 원본은 `Downloads/미루 오늘의 루틴.zip` (SHA-256 `a55e4c3377714a933a44dc8a56507aa3ee86214fd48661bfba1012dbe8f1c8fa`)이다. 이식 기준은 사용자가 가져온 다운로드 ZIP 안의 `miru-routine-web-result.zip` (SHA-256 `5d7cc266b2945ac4a2ba4a723f735ed589ef489294ebc468a767228f6c924b72`)이다. 예시 일정·SQLite·웹 백엔드·결제/광고는 별도 범위다.
- **오늘**에서 날짜와 지금·다음 일정, 루틴 완료율과 시간순 목록을 본다. **원형으로 보기**로 24시간 시간표를 열고, 일정은 화면 하단에서, 루틴은 **더 보기**에서 추가한다. 루틴의 추가·편집·삭제·완료는 같은 루틴 데이터에 반영된다. 겹치는 항목은 서로 다른 반지름에 표시한다. 시작과 종료가 같은 입력은 저장 버튼에서 제한한다.
- **일정 추가**로 날짜가 있는 일정을 만든다. 날짜를 선택하면 그날의 일정과 루틴을 함께 볼 수 있다. 일정의 원형 호와 목록 행은 같은 상세를 열고, 루틴 호는 기존처럼 목록으로 이동한다. 날짜 일정은 기록한 날짜와 시각을 기기의 현지 시각으로 유지하며, 자정을 넘으면 양쪽 날짜에 해당 구간을 같은 일정으로 표시한다. 고정·유연은 상세에서 지정해 저장한다.
- `morning_routines/routines`의 기존 ID·이름·시작 시각·완료 날짜를 읽고 첫 저장에서 새 형식으로 기록한다. 종료 시각이 없는 루틴은 점으로 표시하고 편집에서 종료 시각을 정할 수 있다. 새 루틴의 종료 기본값은 시작 30분 후다. 완료 체크는 조작한 시점의 기기 날짜에 기록된다. 자정 이후의 완료율은 새 날짜를 사용하며, 루틴을 모두 지운 상태도 재실행 후 유지된다.
- **기상 설정**은 기존 WiZ·알람 경로와 `sunrise_settings`를 사용한다. 앱 ID는 `com.mysunrise.mobile`이다.
- **페이드와 조명 상태 설정**에서 일출의 밝기 변화 방식과 단계 수를 고르고, 전구가 꺼져 있거나 켜져 있을 때의 동작을 정한다. 45초 미리보기는 편집 중인 값으로 실행하며 종료 후 조명을 복구하고 기상 설정을 저장하지 않는다.
- **지금 조명 조절**에서는 밝기·색온도를 약 4초에 걸쳐 바꾸고 WiZ 값을 다시 읽는다. **GPT 조명 제안**은 JSON 미리보기와 적용을 지원한다. 제어에 서명이 필요한 전구는 공식 WiZ 로컬 통합 JSON을 가져온다. 키는 AndroidKeyStore로 보호한다.
- **24시간 조명 시간표**는 기상 탭에서 연다. 등록한 전구에 이름 있는 프리셋을 배치하고 원형 또는 목록에서 같은 시간대를 편집한다. 아침 햇살, 밤 페이드아웃, 꺼짐을 기본으로 제공한다. 예약은 시간이 시작될 때 프리셋을 적용하며 종료 뒤 조명을 바꾸려면 다음 시간대에 배치한다. 자동 실행을 켜려면 알람 권한이 필요하다. [조명 시간표 검수와 복구](CODEX_NEXT.md#019--24시간-조명-시간표)
- **하루 조명 계획 만들기**에서 일어나기·외출·취침 시간을 고르면 해돋이, 외출 시 꺼짐, 밤 페이드, 야간 꺼짐을 미리 보고 함께 저장할 수 있다. 기존 같은 전구 예약과 겹치면 해당 시간대를 표시한다. 화면 위에서 다음 조명을 보고 **오늘만 건너뛰기**를 설정하거나 취소할 수 있다. [하루 조명 계획 검증](CODEX_NEXT.md#0110--하루-조명-계획과-오늘만-건너뛰기)
- **중요 알람과 수면 중 연락**에서 기상 확인, 소리·진동 반복 시간, 선택 사항인 느린 조명 신호를 정한다. 연락처에서 번호를 고르고 수신 전화·문자 알림을 선택한다. 카카오톡은 알림에 표시되는 이름을 그대로 입력한다. 세 경로는 Android 알림 접근을 사용해 휴대폰 안에서 번호나 이름을 대조한다. 수신 전화는 Android 14 이상에서 전화 앱이나 시스템이 발신자 정보가 있는 수신 알림을 전달할 때 작동한다. 설정 후 실제 수신으로 확인한다. [실기기 검수](CODEX_NEXT.md#11월-25일-밤--실기기-페이드와-중요-알람)
- **GPT로 일정 조정**은 저장된 유연 일정 상세에서 연다. 요청과 해당 일정의 시간만 복사해 ChatGPT에서 답을 받고, JSON을 미루에 붙여넣어 미리보기 후 적용한다. 저장 일정이나 루틴과 겹치면 **다음 빈 시간 미리보기**에서 같은 길이로 같은 날짜의 다음 빈 구간을 고를 수 있다. 실제 변경은 확인 버튼으로 저장하며, 적용 직후 **실행 취소**에서 원래 날짜와 시간을 복구할 수 있다. [빈 시간 검증 범위](CODEX_NEXT.md#11월-25일-밤--gpt-일정의-다음-빈-시간)
- **GPT 일정 초안**과 **GPT 루틴 초안**에서 받은 JSON을 미리 보고 저장한다. 같은 초안을 다시 가져오면 기존 항목을 유지한다.
- **주간 일정**에서 앞뒤 주를 살펴보고 날짜나 일정을 눌러 하루 화면 또는 일정 상세를 연다. 새 일정은 매일 또는 매주 반복의 끝 날짜를 지정할 수 있다. 기본값은 매일 7회·매주 8회이고 한 묶음에 최대 90회까지 만든다. 상세에서 **이 회차만 수정** 또는 **반복 묶음 수정**을 고른다. 0.1.6 후보에서는 묶음에 속한 공통 회차 상세의 **반복 끝 날짜 변경**으로 추가·제외 회차 수를 보고 저장할 수 있다. 기간 기록이 있는 묶음은 줄이거나 늘릴 수 있고, 예전 묶음은 확인된 범위에서 줄일 수 있다. 개별 편집한 회차와 완료한 체크 항목이 있는 회차는 기간을 줄여도 남고, 삭제한 회차는 기간을 다시 늘려도 돌아오지 않는다. 시작 10분 전 알림을 누르면 해당 일정 상세가 열린다. [반복 일정과 기존 데이터](CODEX_NEXT.md#반복-일정의-묶음-편집과-회차별-예외)
- **일정 늦추기**에서 유연 일정 한 건의 다음 빈 시간을 찾거나, 뒤의 유연 일정도 순서대로 옮기는 안을 볼 수 있다. 고정 일정에 닿는 제안은 막고, 적용 직후 변경 전체를 되돌릴 수 있다.
- **오늘 → 휴대폰 캘린더 → 휴대폰 캘린더 전체 연결**을 눌러 휴대폰에 표시 중인 Google 및 다른 캘린더를 오늘·주간 일정에서 읽는다. 종일·반복·여러 날 일정도 표시하며, 누르면 원래 캘린더 앱에서 연다. 연결 해제는 표시만 끈다. 별도로 복사한 일정과 ICS 파일은 미루에서 직접 관리할 수 있다.
- **집중**에서 타이머, 취소, 주간 분 목표와 완료시간을 사용한다. **루틴 회고**는 날짜별 완료 기록을 보여 주고, 휴식일을 완료율 계산에서 뺀다. 완료가 적은 루틴은 10분으로 줄이는 안을 제안하며 저장 전 편집할 수 있다. 완료 햅틱과 애니메이션도 조절한다. 디버그 빌드의 주간 집중 도전은 USB로 연결된 로컬 시험 서버를 사용한다.
- 빌드는 JDK 21, Android SDK 36과 저장소 Gradle 8.14 Wrapper로 수행했다. `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` 통과, APK 서명과 패키지 메타데이터 확인. 디버그 APK는 [`app/build/outputs/apk/debug/app-debug.apk`](app/build/outputs/apk/debug/app-debug.apk)다. 실기기 인수 순서는 [CODEX_NEXT.md](CODEX_NEXT.md)를 따른다.

## 공개 웹 작업본

웹 에이전트용 Android 소스와 합성 미리보기는 기존 공개 GitHub의 [미루 작업 브랜치](https://github.com/AgenticLab-SH/aicc-web-agent-lab/tree/miru-android-web-lab-20261122)에 있다. 기준 커밋 ZIP, 공개 전 검사와 다음 프롬프트는 [CODEX_NEXT.md](CODEX_NEXT.md#05-미루--공개-웹-작업본)에 기록했다.

## 기존 기상 기능의 목표

Operate an existing Philips WiZ Wi-Fi color bulb from an Android phone. At user-set wake time, raise light from warm dim white for 30 minutes then play a phone alarm. Computer, Home Assistant, and Matter hub are not required at runtime.

## 기존 기상 기능의 범위

- No control over Samsung Clock alarms or other apps' private alarms.
- No cloud credentials, paid APIs, public endpoints, or internet-exposed WiZ port.
- No automatic calendar changes, factory resets, firmware updates, or modification of existing WiZ schedules.
- Phone-only wake-up runs independently of ChatGPT and the PC.

## Device prerequisites

- WiZ app already paired; WiZ > Settings > Security > Allow local communication ON.
- Phone and lamp on the same local Wi-Fi, router isolation OFF.
- IKEA NOT lamp stays physically powered ON.
- Android precise alarms permission, notifications, and appropriate battery restrictions handled in-app.

## App contract

1. The phone sends JSON UDP messages to the specific WiZ bulb IP on port 38899.
2. Query `getPilot`; change light with `setPilot` and validate response.
3. Use Android `AlarmManager.setAlarmClock` for the audible wake alarm; a separate exact alarm starts a foreground service for the 30-minute ramp.
4. Preserve sound alarm if the WiZ request fails, Wi-Fi disconnects, or laptop is off.
5. Reschedule on reboot, time/time-zone change, and permission changes. Never assume alarm permission is granted.
6. Persist wake settings and routine records separately. Protect the optional WiZ local signing key with AndroidKeyStore and app-private no-backup storage.
7. Show a visible armed-state, next wake time, and failure/permission state.
8. Use the default Android clock as a backup until at least seven nights of actual device QA.

## 알람음 출처

- **바람 풍경**은 Membeth의 [Windglockenspiel.Koshi.ogg](https://commons.wikimedia.org/wiki/File:Windglockenspiel.Koshi.ogg)에서 가져왔다.
- **아침 새소리**는 Joseph Sardin의 [Réveil des oiseaux.ogg](https://commons.wikimedia.org/wiki/File:R%C3%A9veil_des_oiseaux.ogg)에서 가져왔다.
- 두 파일은 [CC0 1.0](https://creativecommons.org/publicdomain/zero/1.0/)이다. 미루에서는 약 12초로 잘라 음량과 시작·끝을 조정한 모노 Ogg Vorbis로 포함한다. 원격 재생에 의존하지 않는다. [기상 후 멍함과 멜로디 연구](https://pubmed.ncbi.nlm.nih.gov/33089201/)는 알람음 선택의 참고이며, 이 두 소리의 효과를 별도로 측정한 것은 아니다.

## ChatGPT 일정 연결

`mcp/`에 PC에서 실행하는 일정 조회·변경 미리보기 도구가 있다. `MIRU_SCHEDULE_SNAPSHOT`에 사용자가 선택한 일정 내보내기 파일의 절대 경로를 지정한다. 결과는 미루에서 확인한 뒤 저장한다. `cd mcp; npm test`로 자정을 넘기는 일정, 고정 일정 보호, 미리보기의 원본 보존을 검사한다.

휴대폰에서 **오늘 → 더 보기 → ChatGPT로 일정 만들기**를 연다. 처음에는 **답변 복사해서 일정 만들기**에서 내 ChatGPT를 열고, 받은 답변을 미루로 가져와 저장한다. 연결 키가 있으면 같은 화면의 **연결 키로 제안 받기**를 사용한다. 연결된 사용자는 **새 제안 확인**으로 제안을 검토하고, 연결 설정의 **미루 일정 보내기**로 미루 일정만 서버에 반영할 수 있다. 휴대폰 전체 연결로 표시되는 외부 일정은 휴대폰에서 읽는다. Oracle의 일정 서비스, ChatGPT용 Secure MCP Tunnel, 휴대폰 전용 HTTPS는 각각 연결 상태를 관리한다. [현재 검증 및 남은 확인](CODEX_NEXT.md#12월-3일--chatgpt-미루-mcp-등록-진단) · [ChatGPT 연결 방법](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt)

## 배포와 실기기 검수

- Windows 빌드·서명과 AICC 다운로드 결과는 [현재 기록](CODEX_NEXT.md)에서 버전별로 확인한다. 기존 데이터로 제자리 업데이트한 뒤 설치 버전과 일정·알람·조명 설정을 확인한다.
- 폰에서는 [네 탭 검수](DESIGN.md#변경-검수)와 잠금 상태의 알람·미루기·종료, WiZ 일출·소등, Wi-Fi 단절과 재부팅 뒤 예약을 확인한다. 이전 버전의 성공과 최신판에서 확인한 결과는 날짜별 기록에서 확인한다.
- ChatGPT 미루 일정의 연결·제안 수신·폰 저장·되돌리기는 [기존 실사용 시험](CODEX_NEXT.md#12월-3일--chatgpt-미루-mcp-등록-진단)에 기록했다. 새 버전에서는 기존 연결 상태와 일정 적용 경로를 확인한다.

## Installation after code is built

평소에는 **AICC → 내 앱 → 미루**에서 설치 파일을 받는다. 직전 버전이면 **업데이트**, 그보다 오래된 버전이면 **처음 설치**에서 파일을 받은 뒤 Android에서 **업데이트**를 선택한다. 아래 USB 디버깅 절차는 로컬 개발판을 검수할 때 사용한다.

0. Set up JDK 21 and Android SDK 36 including Platform Tools. The Gradle Wrapper pins the 8.14 distribution checksum. Build and test on Windows with `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest`.
1. Enable Android Developer Options and USB debugging on the phone.
2. Connect a USB data cable; accept the phone's RSA authorization prompt.
3. Check `adb devices -l`; if more than one device is attached, use `adb -s SERIAL`.
4. From Windows, run `.\scripts\build-install.ps1 -Serial SERIAL` to build, update in place, and launch. The script can also select a single ADB-authorized device. For an already built debug APK, the install command is `adb -s SERIAL install -r app\build\outputs\apk\debug\app-debug.apk`.
5. Open 미루, grant the requested alarm/notification permissions, enter the bulb IP, and test on/off.
6. First trial: set wake time 10 minutes ahead, ramp duration 5 minutes, keep a system-clock alarm as backup.
7. Keep battery and alarm permission changes in the phone's standard settings.

## Engineering references (checked 2026-11-13)

- WiZ local integration: https://www.home-assistant.io/integrations/wiz/
- WiZ UDP protocol reference (community): https://github.com/sbidy/pywizlight
- Exact alarms: https://developer.android.com/develop/background-work/services/alarms
- Foreground service types: https://developer.android.com/develop/background-work/services/fgs/service-types
- Android 17 LAN permission: https://developer.android.com/privacy-and-security/local-network-permission

## Current limits

미루는 `com.mysunrise.mobile`, 캘린더 서클은 `com.cc.alarm`이다. 미루의 신규 전화·문자·카카오톡 수신 조합과 공개 배포의 서명 전환은 별도 검증이 필요하다. 소유자 기기의 업데이트에는 AICC의 기존 서명 APK를 사용한다. [남은 개발과 검수](CODEX_NEXT.md#12월-3일--저녁-검수와-예약-종료)
