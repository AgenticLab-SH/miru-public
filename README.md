# Miru Android and schedule service

미루는 일정, 루틴, 일출·알람·WiZ 조명과 목표 달성을 한 앱에서 관리합니다. [제품 명세와 완료 기준](PRODUCT.md)을 먼저 읽어 주세요.

- Android: JDK 21, Android SDK 36. Windows에서 `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`, Linux에서 `./gradlew :app:assembleDebug :app:testDebugUnitTest`.
- 일정 서버: `cd mcp`, `npm ci`, `npm test`. 별도 인증 키와 시험 데이터는 각자 로컬에서 설정합니다.
- 공개 검토판은 개인 대화·Notion 페이지·개인 일정 서버 기본 주소를 일반 링크 또는 빈 값으로 둡니다. 실제 사용자 데이터와 운영 환경 없이 소스와 합성 시험을 확인할 수 있습니다.
- 설치 및 운영 적용은 미루 담당자가 별도로 검증합니다. 교통은 후순위입니다.
