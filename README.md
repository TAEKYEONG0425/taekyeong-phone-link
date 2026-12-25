# 금콩 (taekyeong-phone-link)

폰(갤럭시 Z 폴드7)을 **직접 보고, 누르고, 미는** 안드로이드 AI 비서 앱입니다.
AI는 **Gemini API 직결**(`generativelanguage.googleapis.com`)로 동작하며, 안전장치는 AI의 판단이 아니라 **앱 코드**가 강제합니다.

## 핵심 기능
- `AccessibilityService` 기반 사람식 조작: 화면 읽기(`get_screen_state`), 누르기(`click_node`/`click_by_text`/`tap_xy`), 스크롤(`scroll`), 밀기(`swipe`), 끌기(`drag`), 글자 입력(`edit_text`), 기다리기(`wait_seconds`), 뒤로/홈(`go_back`/`go_home`)
- **실시간 화면 사진(비전)**: 화면을 읽을 때 노드 목록과 함께 실제 스크린샷(JPEG)을 Gemini에 보낸다. 그림 버튼·웹뷰·체크박스처럼 글자가 없는 요소도 사진을 보고 좌표로 누른다
- **상시 유지**: 시간 제한 타이머와 지문 잠금이 없다. 접근성이 켜져 있는 동안 늘 활성이고, 헤더의 ⏸/▶만이 쉬게 하고 다시 깨운다. 화면이 꺼지면 3D 움직임과 방 확인만 쉰다
- **즉시 일시정지**: ⏸는 AI 루프를 즉시 멈추고, AI가 스스로 풀 수 없다(재개는 폰 주인의 ▶)
- **"금콩 보는 중 👀" 상단 배지**: 읽는 동안 화면 위에 표시
- **루미(Lumi Orb) 3D 펫**: 투명 WebView 안에서 WebGL2로 그리는 유리 구슬 — 시안/바이올렛 오로라 코어, 서로 다른 각도로 도는 빛 고리 2개, 발광 눈. idle이면 둥둥 떠서 5~8초마다 빈 곳으로 산책하고, work면 고리가 빨라지며 AI가 누를 지점으로 먼저 출동하고, alert는 빛 파동과 함께 튀어오르고, paused는 어둡게 숨쉰다. 짧게 누르면 채팅이 열리고, 꾹 눌러 끌면 그 자리로 옮겨진다(놓아둔 자리에 머물고, 그때는 설정의 「펫 산책」 스위치가 꺼져 한 번 켜면 산책이 돌아온다, 외부 CDN 없이 오프라인 즉시 로딩)
- **루미 말풍선 알림**: 채팅이 닫혀 있을 때 방 새 글(1분마다 확인, 내 글 제외)·일 완료·오류·멈춤을 흰 말풍선으로 6초간 보여 주고, 누르면 해당 모드의 채팅이 열린다
- **🎤 음성 입력**: 오버레이 입력칸의 🎤로 Android `SpeechRecognizer`(ko-KR)를 불러 말한 내용을 입력칸에 채운다. 권한·기기 미지원은 안내로 알린다
- **오버레이 패널**: 미니미 아이콘·연결 상태·닫기·눈 끄기/켜기, **투명도 슬라이더(30~100%, 실시간·저장)**, 크기 조절 핸들(드래그/접기)
- **🤖 제미나이 / 🏢 태경비서방 모드 전환**: 제미나이는 폰 조작 AI와 대화, 태경비서방은 방 글을 말풍선으로 보여 주고 **주인이 보내기를 눌렀을 때만** 방에 글을 쓴다
- **오버레이 프리셋 4종**: `📋 방 목록 신청` · `🎁 카톡 체험단` · `👕 무신사 체험단` · `✅ 이 상품 신청` (길게 누르면 입력칸에만 채워 넣음)
- **태경비서방 연동(오라클 방 JSON API)**: 방에 올린 미신청 목록을 읽어 그 목록의 상품만 신청한다(`fetch_office_messages`). 읽기는 `GET /api/rooms/{방}/messages?after={커서}`, 쓰기는 `POST /api/rooms/{방}/messages`(패널의 「보내기」만), 방 목록은 `GET /api/rooms`이며 셋 다 `X-Mailbox-Key: <방 주인 열쇠>` 헤더 하나로 인증한다. 열쇠는 폰에만 저장되고 이 저장소에는 들어가지 않는다
- **금융 앱 강제 차단 + 차단 기록**: 은행·증권·카드·페이 앱 패키지 감지 시 "금융 앱이라 열 수 없습니다". 차단할 때마다 최근 20건(`MM-dd HH:mm:ss · 사유 · 앱명`)을 폰에 남기고 앱 화면 카드에 보여 준다
- **비밀번호·OTP 보호**: 비밀번호/OTP/보안키패드 화면은 입력값을 `[PROTECTED]`로 가리고 스크린샷을 원천 차단
- **홈 화면 위젯(4×2)**: `금콩` 상태 헤더 + 가운데 커스텀 슬롯(AI의 최근 한 줄) + `🎤 음성명령`·`🔄 새로고침`·`앱 열기`. 위·아래로 늘일 수 있고, 🎤는 대기 토글과 상관없이 한 번만 듣는다. 값을 채우는 문은 `WidgetState.setSlot()` 하나라 나중에 다른 정보를 꽂기 쉽다
- **「금콩아」 호출어 대기**: 설정 스위치를 켜면 포그라운드 서비스(`microphone`)가 음성 인식을 계속 다시 걸고, "금콩아"(금공·김콩·김공·금고·금코·긍콩·궁콩·근콩·금광 같은 흔한 오인식 포함, 음절 사이 공백 무시)가 들리면 진동+삑으로 알린 뒤 이어지는 말을 기존 명령 파이프라인으로 넘긴다. 상시 알림의 「끄기」로 언제든 닫는다. **v5.0.0에서 앱 이름과 함께 부르는 이름을 「금콩아」로 되돌렸고, 옛 이름 「링콩아」로는 깨우지 않는다**
- **하단 탭 다섯 (v4.7.0 → v5.0.0)**: `홈허브`(오라클 홈허브 웹 화면) · `업무판`(멀티 AI 업무방 작업판) · **`GEMS`**(오라클 중계 또는 PC 게이트웨이를 보기만 · 실제 스냅샷 열 개 섹션 · 3인 합의(GPT·Gemini·태콩) · `Gems` 방으로 넘기기) · **`가계부`**(「태리 가계부」 웹 화면 + 결제 알림 수집) · `설정`.
- **가계부 탭 (v5.0.0)**: `TAEKYEONG0425/Taeri_budget` 서버(기본 `https://budget.168-110-12-217.sslip.io`)의 웹앱을 WebView로 띄운다. 화면 인증은 가계부 웹의 PIN 로그인 쿠키(`taeri_session`)를 그대로 쓰고, `BUDGET_TOKEN`은 앱이 보내는 결제 알림·서버 확인 요청의 `Authorization: Bearer` 헤더와, 같은 origin의 `/api/…` 요청에만 심는 문서 시작 스크립트(`BudgetWeb.authScript`)로 붙는다. 탭 위 `⚙ 가계부 설정`에서 서버 주소·`BUDGET_TOKEN`·기본 소유자·결제 알림 접근 권한·서버 연결 확인·테스트 알림·전송 대기 재전송·최근 기록 10건을 다루며, CSV 업로드 파일 창과 JSON 내보내기 다운로드를 지원한다.
- **결제 알림 자동 수집 (v5.0.0 → v5.0.3)**: `BudgetNotificationListener`(`NotificationListenerService`)가 카드 8종·페이 5종·은행 앱의 결제 알림만 골라(`BudgetFilter`) 가계부 서버 `/api/ingest/notification`으로 보낸다. **v5.0.2부터는 카카오톡(`com.kakao.talk`)의 공식 알림톡만 예외로 읽는다** — 발신자/제목이 화이트리스트 채널(공과금 `대성에너지`·`한국전력`·`한전`·`도시가스`·`상수도`·`수도요금`·`아파트아이`·`관리비`·`국민건강보험`·`국민연금` + **v5.0.3 카드·은행·간편결제** `삼성카드`·`현대카드`·`KB국민카드`·`신한카드`·`롯데카드`·`하나카드`·`우리카드`·`NH농협카드`·`BC카드`·`씨티카드`·`삼성페이`·`카카오페이`·`네이버페이`·`토스`·`KB페이`·`SOL페이`·`페이코`·`PAYCO`·`국민은행`·`신한은행`·`우리은행`·`하나은행`·`기업은행`·`iM뱅크`·`대구은행`·`수협`·`신협`·`새마을금고`·`SC제일은행`·`전북은행`·`광주은행`·`경남은행`·`제주은행` 등)이고 금액(`…원`)과 고지·납부 또는 결제 낱말(`요금`·`청구`·`납부`·`자동이체`·`출금`·`결제`·`고지`·`승인`·`입금` 등)이 있어야 통과하며, 일반 개인 카톡 대화는 그대로 차단한다. **v5.0.3부터는 삼성 메시지(`com.samsung.android.messaging`)·구글 메시지(`com.google.android.apps.messaging`)의 공식 금융 결제·입금 SMS도 예외로 읽는다** — 금액·카드사/은행/간편결제 이름·결제 낱말이 모두 있고 차단 낱말이 없을 때만 통과한다(일반 개인 문자·택배·인증번호·광고 문자는 차단). 광고·이벤트·혜택·쿠폰·비밀번호·인증번호 등이 있으면 공식 채널이어도 버리고, 카톡 경로에서만 `청구`를 차단 낱말에서 뺀다(`이번 달 청구금액 45,200원`). 전달 payload의 `appName`은 `카카오톡`·`삼성 메시지`·`구글 메시지`, `title`은 알림톡 채널명/발신자, `text`는 본문 그대로다. 오프라인·서버 장애 때 최대 100건을 폰에 쌓아 두었다가(`BudgetPendingQueue`) 앱을 열거나 다음 알림이 오면 다시 보낸다. **`FinanceGuard`의 금융 앱 화면 조작·접근성 차단은 그대로**이고, 결제 ‘알림’ 읽기만 별도 서비스로 분리했다.
- **홈허브 탭 (v4.4.0)**: `https://home.168-110-12-217.sslip.io`를 WebView로 바로 띄우고, 설정에서 주소를 바꾼다. **https만** 열고, `javascript:`·`file:`·`data:`·`intent:`는 열지 않으며, 홈허브와 같은 호스트(와 하위 도메인)만 이 WebView에 머문다. 다른 https 사이트는 외부 브라우저로 보내 세션을 들고 가지 않는다. **v4.4.6**: 화면의 **사진 올리기**(사진 액자)·**일정 가져오기**(`.ics`)가 폰에서도 열린다 — `onShowFileChooser`가 없어 파일 창이 열리지 않던 자리를 붙였다
- **워크스페이스 탭 (v4.4.0)**: 오라클 방 API의 방들을 카드로 늘어놓는다. 방마다 이름·참여자 배지·**담당 업무 한 줄**·**최근 대화 3개**·**독립 입력창**이 있고, **1열(접힌 폰)/2열(600dp~ 펼친 폴드)/3열(1000dp~ 태블릿)** 로 너비에 따라 바뀐다. 초안·전송 중 상태·커서·요청 간격은 모두 `roomId`별로 갈라 두어 여러 방을 동시에 읽고 써도 섞이지 않는다. 오른쪽 위에는 **링콩이 실제로 센 Gemini 오늘 사용량**만 표시한다(바깥 계정의 가짜 %는 표시하지 않는다)
- **`@이름` 자동완성 (v5.0.8)**: 방 상세(`etDetailDraft`)와 방 카드(`etRoomDraft`) 입력창에서 `@`를 치면 이 방 참가자(짧은 이름) + `전체`·`피클`·`all`·`모두` + `태경` 후보가 뜨고, 치는 대로 한글 부분 일치·초성(`ㅌ` → 태콩·태경, `ㄱ` → 금콩·귤콩·태경)으로 걸러진다. 고르면 `@이름 `(공백 한 칸, 이미 뒤에 공백이 있으면 겹치지 않음)이 들어가고 커서는 그 뒤에 남는다. NORR 웹(aigit PR #38)과 같은 규칙이며 이미 부른 이름은 목록에서 빠진다
- **방 들어가기 (v4.4.2)**: 워크스페이스 방 카드의 제목·최근 대화·「들어가기 ›」를 누르면 **그 방 안으로** 들어가 워크스페이스 영역 전체(가로 꽉 참 + 세로 전체 높이)를 대화방으로 쓴다. 상단 바(`← 방 목록`·방 이름·참여자 배지·담당 업무 한 줄·↻), 가운데 **최근 30~50줄**(줄바꿈 유지·마크다운 기호 정리, 새 글은 맨 아래로), 하단 방별 입력창·「보내기」. 초안·전송 중 상태는 목록 카드와 같은 자리라 어디서 쓰다 나와도 남는다. `← 방 목록`과 Android 뒤로가기 모두 목록으로 돌아온다. **방이 하나뿐이면 폴드7을 펼쳐도 1열로 화면 폭을 다 쓴다**
- **Pickle Desk 워크스페이스 (v4.4.3)**: 방 카드의 대화가 **화자 아바타·고유색·말풍선**으로 갈리고(금콩 초록·태콩 하늘·귤콩 분홍, 병석은 `avatar_url` 우선), 넓은 화면에서 **왼쪽 사이드바**(업무방 목록·계정 연결·오늘 사용량 요약), 상단 **상태 필터·글자 크기·열 수·전체 새로고침** 도구 모음이 붙는다. 사용량·한도는 방마다가 아니라 워크스페이스 홈에서 한 번에 보고, 지어낸 `%` 대신 `한도 조회 미지원`만 적는다
- **피클 한도 상태바 (v4.4.7)**: 왼쪽 사이드바의 `업무방` 목록 아래·`+ 새 업무방` 위에 피클별 **100%→0% 진행률 바**(금콩 초록 `#22C55E`·태콩 하늘 `#38BDF8`·귤콩 분홍 `#F472B6`, 새로 연결한 피클은 이름별 고유 색 순환)를 둔다. 값은 aigit `GET /api/peers?v=2`의 피클 세션 `quota`/`quotaRemainingPct`(12-10)이고, 다 쓴 피클은 `한도 소진`+0%, 한 번도 못 받은 피클은 `—`+회색 트랙만 — **0%/100%를 지어내지 않는다**. 좁은 화면(폴드 접힘·사이드바 접기)에서는 같은 값이 상단 가로 칩 줄로 보인다
- **참가자 팝업 (v4.4.7)**: 방 머리의 `pickle dots +2` 칩을 누르면 그 방의 **전체 참가자**(아이콘·이름·종류 `pickle`/`닷`·상태 `돌고 있음`/`연결됨`/`초대 대기`/`나감`)와 피클이면 **`남음 OO%`**(또는 `한도 소진`) 배지를 팝업으로 보여 준다. `GET /api/rooms/{id}`의 `people[]`·`typing[]`을 읽고, 읽은 목록은 폰에 저장해 다음에 바로 연다
- **뮤즈 한도 게이지 (v4.4.9)**: 사이드바 한도 상태바가 피클 셋만이 아니라 **한도를 가진 뮤즈 참가자(`쿵`·`콩`)** 까지 같은 목록에 보여 준다 — 금콩·태콩·귤콩이 맨 위, 뮤즈들은 그 아래 이름순. 피클은 한도를 못 받아도 `—`로 자리를 지키고, `machine`이 `pickle`이 아닌 세션은 `quota`/`quotaRemainingPct`가 있을 때만 붙는다(한도 없는 오르카·웹 손님은 빠진다)
- **호출어 인식률·음성 응답 (v4.4.8)**: 인식 결과의 **후보 목록 전체**(최대 5개)를 순서대로 보고 호출어를 찾아, 1순위를 틀려도 2·3순위에서 "금콩아"를 잡는다. 오인식 후보에 `김공아`·`금고아`·`금코아`·`긍콩아`·`궁콩아`·`근콩아`·`금광아`를 더했다. **"금콩아"만 부르면 `"네, 말씀하세요"`라고 TTS로 답한 뒤**(말이 끝난 다음, 안전 타임아웃 2.5초) 명령을 듣는다 — 말하는 동안에는 인식기를 닫아 두어 자기 목소리를 명령으로 받지 않는다
- **호출어 이름 (v5.0.0)**: 폰을 깨우는 말이 **「금콩아」**다. 인정하는 오인식은 `금공아`·`김콩아`·`김공아`·`금고아`·`금코아`·`긍콩아`·`궁콩아`·`근콩아`·`금광아`이고, 「금」·「콩」 하나로는 깨우지 않는다. 경위: v4.5.0~v4.9.4는 「링콩아」였다가 v5.0.0에서 앱 이름과 함께 「금콩아」로 돌아왔다
- **홈허브 마이크 양보 (v4.5.0)**: 홈허브 탭의 웹이 마이크를 잡으면(`getUserMedia` 권한·`LinkongVoice.micStart()`) 호출어 대기가 인식기를 닫고 비켜 주고, 웹이 놓으면(`micStop()`·화면 이동·임차 90초 만료) 스스로 다시 듣는다 — 둘이 같은 마이크를 뺏던 `ERROR_RECOGNIZER_BUSY`가 사라진다
- **키보드가 올라오면 하단 탭 숨김 (v4.5.0)**: 워크스페이스·대화방에서 키보드가 올라와 있는 동안 58dp 하단 탭(`홈허브·워크스페이스·설정`)을 숨겨 대화가 그만큼 더 보인다. 키보드가 내려가면 다시 보이고, 홈허브·설정 탭에서는 값을 넣는 중에도 화면을 옮길 수 있게 그대로 둔다
- **「@태경님」 알림 (v4.5.0)**: 업무방에서 동료가 `@태경님`이라고 부르면 알림 창에 `방 이름 · 나를 불렀어요`와 보낸 사람·한 줄이 뜨고, 누르면 그 방이 바로 열린다. 내 글·안내 글은 알리지 않고, 처음 보는 방은 조용히 경계만 배우며, 같은 글은 한 번만 알린다(방별 글 번호를 폰에 남긴다). 채널 `금콩 · 나를 부름`은 따로 끌 수 있다
- **웹 음성 다리 `window.LinkongVoice` (v4.5.0)**: 홈허브·NORR 웹 화면이 폰의 음성을 쓸 수 있다 — `speak(문장)`·`stop()`(TTS), `listen()`(위젯 🎤와 같은 한 번 듣기), `micStart()`·`micStop()`(호출어 대기 양보), `available()`·`version()`. 홈허브와 같은 사이트의 페이지만 쓸 수 있고, 웹이 보낸 글은 300자까지만 말한다. 기존 비서실 HTTP 연동(`HomeHubRelay`)과 네이티브 대화 그리기(`DeskUi`)는 그대로다
- **키보드·대화방 머리 (v4.4.10)**: 키보드가 올라오면 창이 그만큼 줄어(`adjustResize`) **최근 대화가 키보드 바로 위까지 따라 올라온다** — 위로 올려 지난 글을 읽는 중이면 읽던 자리를 지킨다. 대화방 머리는 제목 한 줄(`← 목록`·방 이름·상태·↻)로 낮추고 참가자 칩·담당 업무를 한 줄에 붙였으며, **키보드가 올라와 있는 동안에는 그 둘째 줄을 접어** 대화가 보이는 자리를 더 넓힌다
- **홈허브 릴레이 수신 (v4.3.0)**: 홈허브(`Taekyeong_Homehub`)가 큐에 넣은 명령(거실 조명 같은 집 안 조작·홈브레인·이마주·노크타운·LG ThinQ)을 접근성이 켜져 있는 동안 4초마다 가져가 기존 AI 루프로 실행하고 결과를 `POST /api/relay/result`로 돌려준다. 차량·도어락은 기본 거절, 같은 명령 id는 한 번만 실행. **v4.4.5**: 대상 앱 패키지(`packageName`·ThinQ)가 오면 앱을 직접 띄우고, 앞에 금콩 화면이 있어도 막히지 않으며, 실패·중단은 `ok:false`로 보고한다
- **LG TV 직접 제어 (v4.7.4)**: 홈허브가 보낸 TV 명령(`tv`·`lg_tv`)을 앱 누르기 대신 집 Wi-Fi 안에서 이 폰이 직접 처리한다 — 전원 켜기는 **WOL**(UDP 매직 패킷, `AA:BB:...` MAC), 끄기·볼륨·음소거·앱 실행은 **webOS SSAP**(`ws://TV주소:3000`, 등록·페어링 키 저장). 처음 한 번은 TV 화면의 연결 요청을 허용하면 되고, 그 키는 폰에만 저장된다. TV 주소는 **집 안 주소만** 받고(공개 주소 거절), 설정이 없으면 예전처럼 LG ThinQ 앱을 눌러 처리한다. 설정의 「LG TV 직접 제어」에 주소·MAC을 적는다
- **무료 한국어 음성 (v4.7.4)**: 기기에 이미 있는 안드로이드 기본 한국어 TTS(오프라인 음성 우선)로 말한다 — 유료 API도 새 의존성도 없다. 응답 글의 별표·백틱·목록 기호·이모지·URL은 지우고 문장 단위로 나눠 차례로 읽어 쉼이 생긴다(호출어 응답·`LinkongVoice.speak` 둘 다 같은 규칙)
- **버전 한 곳 (v4.7.4)**: User-Agent `Linkong/4.7.4 (Android)`를 `LinkongVersion` 한 값에서 만든다 — 네 파일에 흩어져 있던 버전 문자열이 어긋나지 않는다
- 시스템 프롬프트: `app/src/main/assets/ai_guide.txt`
- **GEMS 검색 이력 (v4.8.1)**: `searchers.closing_scan`(종가 검색 **전체** 결과·검색기별 중복·제외 사유·최종 압축 후보) · `search_history.session`(장중 누적 포착·최초/최근 시각·가격·6호 뉴스·AI 판단 이력) · `system.system.live_scan`(지금 장중 포착, `ttl`·`authority`) · `system.system.funnel`(전체 포착 ↔ 유료 AI 분석 대상)을 화면에 붙였다. 큰 목록은 `zlib+base64` 를 앱에서 풀고 `bytes` 길이를 검증하며, 검색기·중복 수·종목·날짜로 조회한다. 날짜별 이력은 오라클 `GET /api/gems/scan-days`·`scan-log/{day}` 를 먼저, PC 사설 `GET /api/v1/swing/scan-log/{day}/{group}` 을 다음으로 부른다. 이력 화면에는 주문·취소·검토 제출 버튼이 없다

## v5.0.13 변경 (versionCode 65) — GEMS 반원 계기판(눈금형) 게이지 UI · 실폰 버그 수정

GEMS 탭 맨 위 시장 심리 카드의 공포·탐욕 표시를 시안 2(자동차 속도계·연료계처럼 생긴 **반원 눈금형 계기판**)로 바꾸고, 실폰 화면에서 보이던 잘림·빈 값을 고친 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **미국 · 한국 2열 반원 계기판 (`GemsSentimentDialView`)**: 기존 가로 막대 2개를 없애고, 둥근 모서리·옅은 테두리의 따뜻한 오프화이트 카드 두 장(왼쪽 `미국`, 오른쪽 `한국`)으로 나란히 배치합니다.
  - 카드 머리: 왼쪽 굵은 나라 이름, 오른쪽 작은 회색 출처(`CNN Fear & Greed` · `KOSPI·환율·VIX 합성`, 서버 `source`가 있으면 그 값). 출처는 좁은 폰 폭에서 한 줄 말줄임(`ellipsize`)으로 겹치지 않게 처리합니다.
  - 반원 아크: 0~100을 180°(왼쪽→오른쪽)로 펴고 파랑 → 하늘 → 연회색 → 주황 → 빨강 그라데이션.
  - 눈금: `0 · 25 · 50 · 75 · 100` 큰 눈금(진한 남색 선 + 작은 숫자)과 5단위 잔눈금(옅은 회색).
  - 바늘: 값에 맞춰 도는 가운데 뾰족 바늘 + 아래 빈 원 허브. 탐욕 구간(56 이상 또는 탐욕 상태)은 빨강, 그 외는 짙은 남색(시안: 미국 54.3 남색 `중립`, 한국 58.6 빨강 `탐욕`).
  - 아래 큰 점수(`54.3`)와 한글 상태(`중립`·`탐욕` …)만 적습니다. 옛 하단 `0 · 극단적 공포 … 극단적 탐욕 · 100` 글자와 영문 등급(`neutral · 출처 …`, `greed · 출처 …`, `unknown`)은 완전히 제거했습니다. 영문 `rating`/`label`이 와도 한글 상태로만 바꿔 보여 줍니다(`GemsSentiment.displayStatus`).
  - 점수가 없거나 자료가 없으면 바늘을 0에 두지 않고 `-` · `데이터 없음`으로 표시합니다. 로딩·일부 누락·404(미배포)·오류·토큰 없음·직전 값(이전 값 표시) 상태는 기존과 같이 안전합니다.
- **상단 상태 알약 세로 잘림 수정 (`tvGemsStatus`)**: 좁은 폰에서 `오라클 연결됨 · 실행 상태 확인 불가 · PC 자료 연결 끊김 …`이 두 줄로 넘칠 때 둘째 줄이 잘리던 문제를 고쳤습니다. XML의 `maxLines="1"`·`ellipsize="end"`를 풀고(`wrap_content`), 위아래 여백(10dp)과 줄 간격(2dp)을 주며, `GemsPanel.bind`도 한 줄 고정을 해제합니다.
- **PR #54 검토 정리 (`GemsSentiment.kt`)**:
  - `ma_trend` 지표 키의 기본 이름을 `이평선 추세`로 추가.
  - 관심종목 시세 실패(`signal == unknown`이고 가격이 없거나 0 이하)는 `0원 · +0.00%` 대신 `-` · `데이터 없음`으로 표시(`watchMissing`·`watchChangeLabel`·`watchDetailLabel`).
  - 야후 파이낸스 종목 기호(`^VIX`·`005930.KS`·`BRK-B`·`KRW=X`·`CL=F`)의 `^ . - =`를 허용하되 `/ ? # 공백 ..`·과도한 길이는 거절하고, 경로에는 각 기호를 UTF-8 URL 인코딩해서 넣습니다(`validSymbol`).
- **버전**: `versionName 5.0.13` / `versionCode 65`, `User-Agent` `Linkong/5.0.13 (Android)`, 설정 화면 하단 표기 `v5.0.13`.
- **시험**: `gradle :app:testDebugUnitTest --offline --no-daemon` — **753 tests, 0 fail, 0 error, 1 skip(기존)**. `GemsSentimentTest`에 계기판 각도·바늘 색, 한글 상태 라벨(영문 등급 비노출), `ma_trend` 라벨, 관심종목 빈 시세, 야후 종목 기호 허용·거절·인코딩, 반원 계기판 연결·옛 글자 제거·상태 알약 레이아웃 시험 6개를 추가했습니다.

## v5.0.12 변경 (versionCode 64) — GEMS 시장 심리·타이밍 대시보드 (공포·탐욕 · 종합 타이밍 · 핵심 지표 · 뉴스 · 관심종목)

금콩 측 요청으로 GEMS 탭 **맨 위**에 시장 심리·타이밍 카드를 추가한 빌드입니다. 태콩(`@taekong4`) 백엔드와 맞춘 `GET /api/gems/market-sentiment?symbols=490470`을 오라클 중계 주소와 기존 `GEMS_RELAY_TOKEN` Bearer로 **읽기만** 합니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다. 아래의 기존 GEMS 화면(시장 한눈에 · 원격 상태 · 실거래/스냅샷/게이트웨이 카드)은 그대로 유지합니다.

- **공포·탐욕 게이지 (`GemsSentimentGauge`)**: `fearGreed.us`·`fearGreed.kr`의 0~100 점수 바(파랑 공포 → 회색 중립 → 빨강 탐욕) + 점수·라벨·`rating`·`source`. 서버가 `label`을 비우면 점수로 `극단적 공포 · 공포 · 중립 · 탐욕 · 극단적 탐욕`을 고릅니다. 점수는 0~100으로 자릅니다.
- **종합 타이밍 배지**: `verdict.action` `buy` → **분할매수 구간**(초록) · `watch` → **관망**(주황) · `caution` → **과열·주의**(빨강) · 그 밖/모르는 값 → 판단 대기(회색). 점수(`verdict.score`)가 있으면 `OO점`, 한줄 근거(`verdict.reason`)와 서버 라벨(`verdict.label`)을 함께 보여 줍니다.
- **핵심 지표 4종 신호등**: `indicators[]`를 2열 카드로 — 초록(`good`)·노랑(`neutral`)·빨강(`caution`)·회색(모름) 신호 점 + 이름·값·`note`. 서버가 `label`을 비우면 키(`vix`·`usdkrw`·`ma_alignment`·`rsi14`)로 `VIX 변동성 · 원/달러 · 이평선 배열 · RSI(14)`를 채웁니다.
- **뉴스 심리 요약**: 톤 배지(`toneLabel`, 없으면 `tone`) + 한줄 요약(`summary`) + 헤드라인 최대 6건. 헤드라인의 `url`이 `http`/`https`이고 호스트가 있을 때만 파랗게 눌러 외부 브라우저로 열고, `javascript:`·`file:`·`data:`·`intent:`·상대 주소는 링크로 만들지 않습니다(`GemsSentiment.safeUrl`).
- **관심종목 미니 체크**: `watchlist[]`의 이름·종목코드 · 현재가 · 등락률(국내 관례 빨강↑/파랑↓) · RSI(14) · 이평선 상태(`maStatus`) · 신호.
- **새로고침**: 카드 머리의 `↻` 버튼과 기존 GEMS 상단 `↻`(`GemsPanel.refresh(force=true)`) 모두 시장 심리를 다시 읽습니다. 진행 중에 다시 누르면 끝난 뒤 한 번 더 읽고, 응답은 `cacheTtlSec`(기본 300초, 60~900초로 제한) 동안 재사용합니다.
- **상태 처리 — 어떤 실패에도 크래시·빈 화면이 없습니다**:
  - 로딩: `시장 심리를 불러오고 있어요…`
  - HTTP 404(미배포): `시장 심리 API가 아직 서버에 배포되지 않았습니다(HTTP 404)` + 「다시 시도」
  - HTTP 502·503·5xx·타임아웃·연결 실패·비-JSON·`{ok:false}`: 사유 안내 + 「다시 시도」
  - 중계 토큰 미설정: 네트워크를 부르지 않고 `GEMS 중계 토큰이 비어 있습니다 · GEMS 탭 오른쪽 위 ⚙ 설정에서 중계 토큰을 넣어 주세요`
  - 직전 성공 값이 있으면 실패해도 지우지 않고 `최신 갱신 실패 · 이전 값 표시` 배너와 함께 남깁니다
  - 필드가 빠지거나 `null`·빈 배열·모르는 `action`/`signal`이어도 섹션별로 `미수신`/`판단 대기`로 안전하게 표시
- **새 파일**: `GemsSentiment.kt`(순수 해석·경로·URL 검증·오류 문구·표시 숫자), `GemsSentimentUi.kt`(카드·게이지·상태), `GemsSentimentTest.kt`(18개 시험). `GemsPanel.kt`는 `sentiment.mount`를 「시장 한눈에」보다 먼저 두고 `detach()`·`refresh()`를 연결했습니다.
- **버전**: `versionName 5.0.12` / `versionCode 64`, `User-Agent` `Linkong/5.0.12 (Android)`, 설정 화면 하단 표기 `v5.0.12`.
- **시험**: `gradle :app:testDebugUnitTest --offline --no-daemon` — **747 tests, 0 fail, 0 error, 1 skip(기존)**. `GemsSentimentTest`가 정상 JSON, 부분 누락·null, 문자열/숫자/잘못된 타입, `action`/`signal` 매핑, 공포·탐욕 경계, 404(미배포)·5xx·401·연결 실패·비-JSON·`ok:false`, URL 검증, 경로·종목 코드, 표시 숫자, GEMS 탭 최상단 연결을 확인합니다.

## v5.0.11 변경 (versionCode 63) — 업무판 방 카드 AI 오피스 펼침 화면 잘림 수정 (폭에 맞춰 높이 자동)

갤럭시 Z 폴드7을 펼친 넓은 카드에서 방 카드 안 AI 오피스 화면의 아래쪽(흐름도·버튼)이 반으로 잘리던 문제를 고친 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **원인**: `roomOfficeHost` 높이가 `208dp`로 고정돼 있었는데, aigit `ui-office.html`의 임베드 장면은 `aspect-ratio:1000/365`로 카드 폭을 따라 커지고 그 아래 `pipe-wrap` 흐름도(대기 57dp / 작업 중 117.8dp)가 붙습니다. 펼친 폴드7 카드(폭 ~490dp)에서는 장면만 179dp라 흐름도가 208dp 밖으로 밀려 잘렸습니다.
- **폭에 맞춘 높이 (`OfficeWeb.cardHeightDp`)**: `ceil(폭 × 0.365) + 120dp`(흐름도 최대 117.8dp + 구분선 1dp)를 계산하고 `220dp`(최소)~`420dp`(최대)로 자릅니다. 접힘 340dp → 245dp, 펼침+사이드바 490dp → 299dp, 펼침 1열 690dp → 372dp, 2열 300dp → 230dp, 3열 230dp → 220dp.
- **폭이 바뀔 때만 다시 계산 (`MainActivity.bindCardOfficeHeight`)**: `roomOfficeHost`의 `OnLayoutChangeListener`에서 실제 폭(dp)이 바뀐 경우(접힘↔펼침·회전·열 변경)만 높이를 다시 넣습니다. 높이를 바꿔도 폭은 그대로라 같은 폭으로 두 번 일하지 않아 레이아웃 반복·깜빡임이 없습니다. XML의 `220dp`는 첫 레이아웃 전 기본값입니다.
- **버전**: `versionName 5.0.11` / `versionCode 63`, `User-Agent` `Linkong/5.0.11 (Android)`, 설정 화면 하단 표기 `v5.0.11`.
- **시험**: `OfficeWebTest`가 장면 비율(1000:365), 접힌 폭·펼친 폴드7 폭·2열·3열 폭, 220~420dp 클램프, 240~820dp 모든 폭에서 장면+흐름도가 다 들어가는지 확인합니다. `OfficeCardLayoutTest`는 `roomOfficeHost` 기본 높이가 220dp인지 확인합니다.

## v5.0.10 변경 (versionCode 62) — 업무판 방 카드 AI 오피스 WebView 자동 로그인 (방 주인 열쇠를 주소에 싣지 않는다)

업무판 방 카드의 AI 오피스 WebView가 `휴대폰·다른 컴퓨터의 QR로 로그인` 화면을 띄우던 문제를 고친 빌드입니다. 원인은 카드가 `/office?room=<id>&embed=1&k=<ownerKey>`로 열린 뒤 303 리다이렉트로 주소에서 `k`가 빠지고, 그 뒤로는 서버 세션 쿠키(`ag_owner_s`) 하나에만 기대던 구조였습니다. 서버 세션은 10개만 남기고 오래된 것을 밀어내므로 다른 로그인·`?k=` 방문이 세션을 밀어내면 카드 ↻(`w.reload()`)처럼 `k` 없는 주소를 다시 여는 순간 `/login`으로 보내져 QR 로그인 화면이 카드 안에 떴습니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **열쇠 없는 오피스 주소 (`OfficeWeb.officeUrl`)**: WebView는 이제 `https://<host>/office?room=<id>&embed=1`만 연다 — 영구 방 주인 열쇠가 주소·WebView 기록에 남지 않습니다.
- **WebView 세션 쿠키 직접 주입 (`OfficeClient.webSession`·`OfficeWeb.sessionCookie`)**: 앱이 이미 가진 방 주인 열쇠를 `X-Mailbox-Key` 헤더로 `POST /api/auth/web-session`에 보내 WebView용 세션을 받고, `CookieManager.setCookie`로 `ag_owner_s=<세션>; Path=/; HttpOnly; Secure; SameSite=Lax`를 WebView 쿠키에 직접 넣은 뒤(저장 콜백을 기다린 뒤) 오피스를 연다. aigit 응답의 `maxAge`를 쓰고 60초~90일로 제한합니다.
- **카드 ↻·설정 저장은 세션을 새로 받아 연다 (`ensureCardOffice(force=true)`·`openCardOffice`)**: `w.reload()`로 `k` 없는 주소를 다시 열지 않고, 새 세션을 받아 쿠키를 갈아 끼운 뒤 다시 연다. 서버 세션이 밀려났어도 ↻ 한 번으로 바로 열립니다.
- **구형 서버 폴백**: `/api/auth/web-session`이 없는 서버(404·405)거나 세션 발급이 실패하면 예전 `?k=` 주소로 폴백합니다(기존 동작 그대로).
- **같은 기기는 세션 한 자리만 (`Prefs.officeWebClientId`)**: 기기마다 한 번 만드는 무작위 16자 표식을 `{"client": "…"}`로 보내, 서버가 같은 기기의 옛 WebView 세션을 정리합니다(10개 세션 한도를 잡아먹지 않음).
- **버전**: `versionName 5.0.10` / `versionCode 62`, `User-Agent` `Linkong/5.0.10 (Android)`, 설정 화면 하단 표기 `v5.0.10`.
- **시험**: `OfficeWebTest`가 열쇠 없는 주소, 세션 주소·본문, 세션 응답 해석(2xx·올바른 값만), 쿠키 속성·이상 값 거부, 쿠키 주소·기기 표식을 확인합니다.

## v5.0.9 변경 (versionCode 61) — NH콕뱅크 `입출금 알림` · 국내 주요 은행 전체 수집 · 거래 동반 `잔액` 통과

사용자가 보낸 실제 NH콕뱅크 캡처(`입출금 알림` / `농협 입금225,000원 12/22 13:47 302-****-8399-91 대구세명학교 잔...`)가 수집되지 않던 문제를 고치고, 국내 주요 은행 전체로 알림 수집을 넓힌 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **은행 앱 목록 확장 (`KNOWN_APPS`·`KNOWN_PACKAGE_PREFIXES`·`isPaymentApp`)**: NH콕뱅크(`nh.smart.nhcok`)·NH올원뱅크(`nh.smart.allonebank`·`nh.smart.nhallonebank`)·NH스마트뱅킹(`nh.smart.banking`)처럼 패키지명에 `bank`/`card`/`pay`/`toss`가 없는 앱을 등록하고, `nh.smart.*`·`com.nonghyup.*` 접두사도 받습니다. KB국민(`com.kbstar.starbanking`·`kbbanksmart` 등)·신한(`com.shinhan.global.sol`·`o2o`)·우리(`com.wooribank.smart.mw`)·하나(`com.kebhana.hanapush`)·IBK(`com.ibk.neobanking`)·케이뱅크(`com.kbankwith.smartbank`)·iM뱅크·BNK부산·BNK경남(`com.knbank.knbank`·`com.knb.psb`)·광주(`com.kwangjubank.*`)·전북(`com.jbbank.jbbank`·`kr.co.jbbank.*`)·제주(`com.jejubank.*`)·수협(`com.suhyup.pes`·`psmb`·`sbank`)·새마을금고(`com.kfcc.mg`·`kr.co.kfcc.mobilebank`)·신협(`kr.co.cu.onbank`·`com.shinhyup.*`)·SC제일(`com.sc.mobanking`·`com.sc.scbank`·`com.standardchartered.*`)·씨티(`com.citibank.mobile`)·산업은행(`com.kdb.*`)까지 포함합니다.
- **은행 줄임말 (`CARD_NAMES`)**: 은행 풀네임과 SMS·알림톡 본문의 줄임말(`KB국민`·`NH농협`·`IBK기업`·`BNK부산`·`BNK경남`·`MG새마을`·`KEB하나`·`농협`·`국민`·`신한`·`우리`·`하나`·`기업`·`카뱅`·`케뱅`·`토뱅`·`씨티`)을 더했습니다. 2~3글자 영문 약어(`KB`·`NH`·`IBK`·`BNK`·`KDB`·`MG`·`KEB`·`SC`)는 앞뒤가 영문자가 아닐 때만 맞춰 `bookbag` 같은 영문 낱말 속 글자에 오탐하지 않습니다. 맨몸 별칭은 알림톡 채널 제목 화이트리스트에서 빼 두었습니다.
- **거래 동반 `잔액` 통과**: `잔액`은 계속 차단 낱말이지만, `입금`·`출금`·`이체`·`결제`·`승인`·`자동결제`·`인출`·`충전` 같은 거래 동작 낱말이 함께 있으면 통과시킵니다(`농협 입금225,000원 … 잔액 1,234,567원`). `현재 잔액 500,000원` 같은 단순 잔액 조회와 `잔액 부족`은 거래 낱말이 있어도 버립니다. 카카오톡 공식 알림톡 경로도 같은 규칙입니다.
- **버전**: `versionName 5.0.9` / `versionCode 61`, `User-Agent` `Linkong/5.0.9 (Android)`, 설정 화면 하단 표기 `v5.0.9`.
- **시험**: `BudgetFilterTest`가 NH콕뱅크 실제 캡처(잘린 문구·전체 문구), NH 앱 접두사, 국내 주요 은행 30여 패키지의 입출금 알림, 단순 잔액 차단·거래 동반 잔액 통과, KB·NH·카뱅 SMS, 영문 약어 오탐 방지를 확인합니다.

## v5.0.8 변경 (versionCode 60) — 네이티브 방 입력창 `@이름` 자동완성 · 고르면 자동 띄어쓰기

NORR 웹(`TAEKYEONG0425/aigit` PR #38, `01f272d`)에 넣은 `@이름` 자동완성을 「금콩」 앱의 네이티브 NORR 대화 입력창 두 곳 — 방 상세 `etDetailDraft`와 방 카드 `etRoomDraft` — 에도 넣은 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **부르기 (`MentionAutocomplete.detect`)**: 글 첫머리·공백·여는 괄호 바로 뒤에 `@`를 치면 후보 팝업이 열립니다. `@`를 지우거나 질의 뒤에 공백·줄바꿈이 오거나 낱말 가운데 `@`면 닫힙니다.
- **후보 (`MentionAutocomplete.candidates`)**: 그 방의 실제 참가자(`GET /api/rooms/{id}` `people[]` 중 `joined`·`invited`, `이름 - 설명`은 앞의 짧은 이름만)를 중복 없이 먼저, 그다음 `전체`·`피클`·`all`·`모두`·`태경`. 이미 초안에서 `@이름`으로 부른 이름은 빠지고, 군집 태그는 자기만 빠져 다른 이름을 숨기지 않습니다.
- **거르기 (`matches`)**: 부분 일치·단어 첫머리·대소문자 무시, 그리고 한글 초성 첫 자모(예: `@ㅌ` → 태콩·태경, `@ㄱ` → 금콩·귤콩·태경).
- **고르기 (`insert`·`replacement`)**: `@질의`를 `@<이름> `로 바꾸며 공백은 정확히 한 칸 — 커서 뒤에 공백이 이미 있으면 그 공백을 써 겹치지 않게 합니다. IME 조합 구간을 먼저 풀고 필요한 자리만 바꿔 입력칸 포커스·키보드를 유지하고 커서는 공백 바로 뒤에 둡니다. 하드웨어 키보드는 ↑↓·Tab·Enter·Escape를 받습니다.
- **팝업**: 비포커스 `PopupWindow`로 입력칸 위에 뜨고(위 자리가 없으면 아래), 최대 252dp 스크롤 — 보내기 단추를 가리지 않으며 바깥을 누르면 닫힙니다. 방 참가자 목록은 저장값을 먼저 쓰고 오래됐으면 뒤에서 한 번 새로 읽어 팝업을 고칩니다.
- **버전**: `versionName 5.0.8` / `versionCode 60`, `User-Agent` `Linkong/5.0.8 (Android)`, 설정 화면 하단 표기 `v5.0.8`.
- **시험**: `MentionAutocompleteTest`가 부르기 조건, 후보 순서·중복·참가 상태, 한글 초성, 이미 부른 이름, 공백 겹침, 문장 중간 커서, IME에 안전한 조각 바꿔 끼우기를 확인합니다.

## v5.0.7 변경 (versionCode 59) — 방 카드 「보내기 ↑」 중복 글 방지: `/office/command` 우선 호출 · 미지원(404·405)만 `/messages` 폴백

v5.0.6에서 카드 「보내기 ↑」가 `POST /api/rooms/:id/messages`와 `POST /api/rooms/:id/office/command`를 함께 불러, aigit PR #32가 배포된 실서버에서 방 글(`@금콩 …`)이 두 번 남던 문제를 고친 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **`/office/command` 우선 호출 (`OfficeClient.sendCard`)**: 카드 「보내기 ↑」는 `POST /api/rooms/:id/office/command` `{"text": "…"}`(`X-Mailbox-Key`)를 먼저 부릅니다.
  - **2xx 성공**: `/office/command`가 방에 `@금콩 …` 글을 직접 남기므로 `POST /api/rooms/:id/messages`를 더 부르지 않고 완료 처리합니다. 해당 카드의 AI 오피스 WebView는 `window.refresh(true)`로 즉시 갱신합니다.
  - **404·405 (구형 서버)**: 아직 `/office/command`가 없는 서버일 때만 기존 `POST /api/rooms/:id/messages`로 폴백합니다.
  - **그 밖의 오류 (400·401·403·429·5xx·연결 실패)**: 기존 메시지 전송 실패와 같은 안내 문구로 실패 피드백을 보여 줍니다.
- **보내기 갈래 (`OfficeWeb.cardSendPlan`)**: `/office/command` 응답 코드로 2xx(`/messages` 미호출·카드 갱신) / 404·405(`/messages` 폴백) / 그 밖(실패)을 가르며, `OfficeWebTest`가 세 갈래를 확인합니다.
- **버전**: `versionName 5.0.7` / `versionCode 59`, `User-Agent` `Linkong/5.0.7 (Android)`, 설정 화면 하단 표기 `v5.0.7`.

## v5.0.6 변경 (versionCode 58) — 업무판 방 카드 「AI 오피스」 WebView 연동 · `/office/command` 지시

태콩 측 `TAEKYEONG0425/aigit` **PR #32**(`feat/ai-office-view`)의 AI 오피스 임베드 화면을 업무판 방 카드 가운데에 붙인 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **방 카드 미리보기 교체 (`item_room_card.xml`의 `roomOfficeHost`, 폭에 맞춰 높이 자동 — v5.0.11)**: 기존 대화 미리보기 상자를 그대로 이어받아 카드마다 `https://<host>/office?room=<roomId>&embed=1&k=<ownerKey>`를 WebView로 띄웁니다(JS·DOM storage·쿠키 허용, `?k=`→세션 쿠키 303 리다이렉트 유지). WebView는 홈허브처럼 코드가 만들며(`MainActivity.createCardOfficeWeb`), 비서실과 같은 origin 밖으로 나가지 않고 위험한 스킴(`javascript:`·`file:`·`data:` 등)은 열지 않습니다. 주소가 같으면 다시 불러오지 않고(`OfficeWeb.shouldLoad`), SSL·HTTP·네트워크 오류 때는 깔끔한 안내 문구(`tvOfficeFallback`)를 보여 줍니다.
- **기존 요소 100% 유지**: 상단 바·방 칩·피클/AI별 한도 게이지·방 카드 머리(`↻`·`↗` 전체화면 채팅방 진입)·담당 업무 줄·참여자 배지·아래 `보내기 ↑` 입력창은 그대로입니다. 카드가 열을 다시 나누거나 탭을 옮길 때 WebView를 정리·일시정지하고(`onPause`/`onResume`, 쿠키 flush), 사라진 방·화면 종료 때 `destroy()`로 누수를 막습니다.
- **카드 입력창 → `/office/command` (best-effort)**: `보내기 ↑`는 기존 `POST /api/rooms/:id/messages`를 그대로 보내고, 이어서 `POST /api/rooms/:id/office/command` `{"text": "…"}`(`X-Mailbox-Key`)로 새 프로젝트·파이프라인을 시작합니다. 서버에 아직 PR #32가 없어 404 등이 와도 메시지 전송을 실패로 처리하지 않고 조용히 무시합니다. 성공(2xx)하면 그 방 카드의 오피스 WebView를 `refresh(true)`로 바로 갱신하고, 이후 폴링(2.5초)이 이어받습니다.
- **새 파일 `OfficeWeb.kt` (`OfficeWebTest.kt`)**: 임베드 URL·명령 URL·본문 작성, 404/오류 내성 응답 해석(`CommandOutcome.ignored`), 같은 주소 재로드 방지, origin/same-site/차단 스킴 판정을 기기 없이 시험합니다. `LayoutStructureTest`에 카드 미리보기 208dp·WebView 컨테이너 구조 검증을 더했습니다.
- **버전**: `versionName 5.0.6` / `versionCode 58`, `User-Agent` `Linkong/5.0.6 (Android)`, 설정 화면 하단 표기 `v5.0.6`.

## v5.0.5 변경 (versionCode 57) — GEMS PC 운영본(`GEMS_R3_CANDIDATE_20261221`) · 신규 심사 진단 API(`rule_diagnostics` v1)

GEMS PC 운영본 업데이트와 태경 님 요청으로 추가된 **신규 심사 진단 API(`sections.system.rule_diagnostics`, version 1)**를 GEMS 탭에 통합한 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로이며, v5.0.4의 GEMS·가계부 `↻` 새로고침 개선을 포함합니다.

- **GEMS 메뉴 8개 구성 (운영 묶음)**: `운영 현황 · 매수 진행 · 자료 준비 현황 · 종목 검색 · 보유 종목 · 매매일지 · 수익률 · 뉴스·공시`를 운영 탭에, 기존 상세(장중 검색·종가 검색·검색 기록·시장 차트·검색기 관리·연결 상태·운용 설정)는 관리 탭에 두었습니다. 운영 현황 맨 위에 2줄 4칸 바로가기(`quickMenu`)와 오늘 심사 요약(`diagBrief`)을 추가했습니다.
- **실거래 9상태 표시 (`GemsStatus.LiveState`)**: `⚪ 실거래 꺼짐` · `🟡 자동 시작 예약 대기`(구체 시각 유지) · `🟠 시작 조건 확인 중` · `🟢 실거래 가동 중` · `🟡 가동 중·신규 매수 제한` · `🟠 종료 처리 중` · `🔴 긴급정지` · `🔴 실행 상태 확인 불가` · `🔴 시작 실패 · {원인}`을 구분합니다. 운영 승인 기간 등록만으로 예약·가동을 지어내지 않고 `system.system.{runner,live,start_pending,stage,next_start_at,emergency_stop,blockers,report,pc_time}`만 봅니다.
- **실거래 켜기·끄기 두 버튼**: `btnGemsLive`(켜기)와 `btnGemsStop`(끄기)을 분리했습니다. 시작 요청 직후·`STARTING` 상태에서 켜기는 비활성, 끄기는 계속 누를 수 있으며(`GemsStatus.action(STARTING) == STOP`), 응답이 지연돼도 시작을 자동 재전송하지 않고 상태만 다시 읽습니다. HTTP 400은 `code`·`reason`·`error`를 그대로 붙이고 `APPROVAL_TIME`(운영 승인 기간 전)을 안내하며, PC 단절 시 마지막 정상 PC 수신 시각을 보여 줍니다.
- **① 매수 진행 현황 (`GemsDiagnostics` + `GemsHome.progressScreen`)**: `summary.all`·`precheck`·`review`·`venues.KRX/NXT`로 전체 심사 건수, 중복 제외 종목 수, **사전 확인과 매수 본심사 구분**, 주문 전송(sent=true는 전송 경로 호출 뜻)·실제 체결 기록, 자료 부족 종목 수, 평균·최장·P50·P95, 40초 초과, 재조회 횟수를 표시합니다.
- **② 자료 준비 현황 (`rule_diagnostics.readiness`)**: 9종(`DAILY_READY·WEEKLY_READY·GRID_READY·OPEN_VOLUME_READY·INTRADAY_BAR_READY·BOLLINGER_READY·TRADE_READY·QUOTE_READY·ACCOUNT_READY`)의 `counts`와 `pct`(0~100, 다시 곱하지 않음)를 진행률 막대로 표시하고, `current == false`면 `마지막 기록`, `at`이 40초 이상 지나면 `과거 자료`, `runner != ACTIVE`면 `실거래 비가동 시점`을 붙입니다. `QUOTE_READY == 0`을 시세 연결 장애로 단정하지 않으며 null과 실제 0을 구분합니다. 작업기(opening·partial_or_missing·missing_all·recovering·requests·wait·worker_error·trade_sec·quote_sec·ready·priorities·account)도 함께 보여 줍니다.
- **③ 종목별 매수 심사 내역**: `recent` 최대 30건과 실제 본심사 `reviews` 최대 50건을 표시하고, 종목을 누르면 다이얼로그에서 `total_ms·queue_ms·attempts·api_count·api_wait_ms·api_max_wait_ms·api_response_ms·history_requests·refresh_count·reason·sent·missing`과 API별 대기·응답, 재조회 기록, 단계별 시간 소비 막대를 보여 줍니다. `_ms`는 초(`31.26초`)로 변환해 표시합니다.
- **④ 매수 차단 사유 분석**: 13종 차단 사유(자료 부족·매수 조건 미충족·뉴스 유효시간 초과·시세 유효시간 초과·계좌 자료 유효시간 초과·대기열 시간 초과·심사시간 초과·API 호출 제한·API 응답 지연·위험 심사 차단·600% 상승 이력 제외·중복 주문 방지·매수 가능 금액 부족)를 막대 그래프로 보여 주고 전체 ↔ 매수 본심사 통계를 전환합니다. 자료 부족을 매수 조건 미충족으로 합치지 않고, 모르는 코드는 원문 그대로 남깁니다.
- **⑤ 전체 심사 이력 검색**: `history.rows_zlib_base64`를 작업 스레드(`Bg.start`)에서 표준 Base64 → `InflaterInputStream` zlib → UTF-8 JSON 배열로 풀고 해제 상한 8,000,000바이트를 지킵니다. `history.columns` 순서로 행을 매핑하고 7종 필터(거래소·전략·단계·종목명/코드 검색·차단 사유·심사시간 긴 순 정렬·전송 여부)와 `total·included·truncated` 표시를 제공합니다.
- **운영본 `buy_progress` 위치 수정**: 실제 오라클 스냅샷의 `sections.system.buy_progress`(섹션 최상위)와 이전 모양(`system.system.buy_progress`)을 모두 읽고, 10단계(`종목 포착 → … → 체결`)·차단 사유 12종·`elapsed_ms`·`last_passed_stage`·`blocked_stage`·`stages[]`를 파싱해 표시합니다. 부분 전송에서 `rule_diagnostics`·`buy_progress`가 빠져도 직전 값을 유지합니다(`GemsMerge`).
- **PC → 오라클 추가 전송 필드**: 아직 미연동인 항목과 키 목록은 `docs/GEMS_PC_TO_ORACLE_FIELDS_KO.md`에 정리했습니다.
- **버전**: `versionName 5.0.5` / `versionCode 57`, `User-Agent` `Linkong/5.0.5 (Android)`, 설정 화면 하단 표기 `v5.0.5`.
- **시험 (`GemsDiagnosticsTest`)**: 실제 스냅샷 모양 파싱(7,579 / 7,575 / 4건, 종목 2,412개, 018310 `R3_RULE_NEWS_STALE` 31.26초), 9종 준비율·current/40초 과거 표시, 13종 차단 사유, 10단계·12종 차단 코드, zlib 압축 해제·8,000,000바이트 상한, 7종 이력 필터, 9상태·`APPROVAL_TIME` 400 사유, 부분 전송 병합을 확인합니다.

## v5.0.4 변경 (versionCode 56) — GEMS·가계부 `↻` 새로고침 개선

GEMS 탭과 가계부 탭의 `↻` 새로고침이 HTTP 캐시에 묶이지 않고 실제로 최신 값을 다시 읽도록 고친 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **GEMS API 캐시 끄기 (`GemsApi.getWith`)**: `connection.useCaches = false`와 요청 헤더 `Cache-Control: no-cache`, `Pragma: no-cache`를 추가해 오라클 중계(`/api/gems/snapshot`)와 PC 게이트웨이 GET이 캐시된 응답을 다시 주지 않게 했습니다.
- **진행 중 누른 ↻ 를 버리지 않음 (`GemsPanel.refresh`)**: `loading`을 `@Volatile`로 두고, 읽는 중에 `force=true` 새로고침이 들어오면 `pendingForceRefresh=true`를 남겨 지금 요청이 끝나자마자 한 번 더 `read(ctx)`를 실행합니다.
- **새로고침 진행·결과 안내**: `force=true` 시작 시 `btnGemsRefresh`가 `…`로 바뀌고 상태줄에 `GEMS 새로고침 중…`을 띄웁니다. 완료 시 `GEMS 최신 상태를 불러왔습니다`(실패하면 `GEMS 새로고침 실패 · 사유`) 토스트를 보여 주며, 버튼을 원래 `↻`로 되돌립니다.
- **가계부 ↻ (`BudgetTab.refreshFromButton`)**: `btnBudgetRefresh`가 WebView 캐시를 비우고(`clearCache(false)`) 현재 주소를 다시 불러오며(`reload()`, 주소가 없으면 기본 주소로 열기) `가계부를 새로고침합니다` 짧은 토스트를 띄웁니다.
- **버전**: `versionName 5.0.4` / `versionCode 56`, `User-Agent` `Linkong/5.0.4 (Android)`, 설정 화면 하단 표기 `v5.0.4`.
- **시험 (`GemsRefreshTest`)**: 수동 새로고침 성공·실패 문구, no-cache 설정, `pendingForceRefresh` 재시도, 가계부 `clearCache(false)`+`reload()` 경로를 확인합니다.

## v5.0.3 변경 (versionCode 55) — 카톡 공식 금융 채널 확장 · 카드·은행 SMS 수집

카카오톡 **공식 금융 채널 알림톡**(카드·은행·간편결제)과 삼성·구글 메시지 앱으로 오는 **공식 금융 결제·입금 SMS**를 「태리 가계부」로 자동 수집하는 안전한 예외를 더한 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **카톡 공식 채널 화이트리스트 확장 (`BudgetFilter`)**: 기존 공과금 채널(`대성에너지`·`한국전력`·`한전`·`도시가스`·`상수도`·`수도요금`·`아파트아이`·`관리비`·`국민건강보험`·`국민연금`)에 카드·은행·간편결제 이름(`CARD_NAMES`)을 더했습니다. `BC카드`·`비씨카드`·`씨티카드`·`수협`·`신협`·`새마을금고`·`SC제일`·`SC제일은행`·`전북은행`·`광주은행`·`경남은행`·`제주은행`·`KB페이`·`SOL페이`·`페이코`·`PAYCO` 등도 `CARD_NAMES`와 카톡 화이트리스트 양쪽에 들어갔습니다. 제목(`title`)이 화이트리스트에 해당하고 금액과 결제·청구·출금·입금·승인 같은 낱말이 있으면 통과하며, 일반 친구 톡방·광고·인증번호·취소는 계속 차단합니다(`청구` 예외 유지).
- **삼성·구글 메시지 공식 금융 SMS 예외**: `com.samsung.android.messaging`·`com.google.android.apps.messaging`은 `IGNORED_PACKAGES`에 둔 채 별도 분기에서 **금액(`hasAmount`) + 카드사/은행/간편결제 이름(`hasCardName`) + 결제 낱말(`hasPayKeyword`)** 세 가지가 모두 있고 `isIgnorable`(광고·인증번호·취소·환불 등)이 아닐 때만 통과시킵니다(예: `[Web발신] 현대카드 승인 김*경 24,500원 일시불`). 일반 개인 문자·택배·인증번호·광고 문자는 그대로 차단합니다.
- **appName 분리**: `ALERT_ONLY_APPS`에 `com.samsung.android.messaging` → `"삼성 메시지"`, `com.google.android.apps.messaging` → `"구글 메시지"`를 더해 `appLabel`과 payload의 앱 이름이 깔끔하게 들어가며, `isPaymentApp`은 기존 결제 앱 목록과 분리된 채 `false`입니다.
- **시험 (`BudgetFilterTest`)**: 카톡 `삼성카드` 알림톡 통과, 삼성 메시지 `현대카드 승인 24,500원` SMS 통과, 일반 문자(`내일 20,000원 보내줄게`) 차단, 일반 카톡 차단, 추가된 카드사·은행·간편결제(`BC카드`·`PAYCO`·`SC제일은행` 등) 카톡·SMS 통과와 광고·인증번호·승인취소 차단, 메시지 앱 `appLabel`·`isPaymentApp` 분리를 확인합니다.
- **버전**: `versionName 5.0.3` / `versionCode 55`, `User-Agent` `Linkong/5.0.3 (Android)`, 설정 화면 하단 표기 `v5.0.3`.

## v5.0.2 변경 (versionCode 54) — 카카오톡 공식 공과금·고지서 알림톡 수집

카카오톡으로 오는 **공식 공과금·고지서 알림톡**을 가계부에 자동으로 담는 예외를 더한 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **공식 알림톡만 읽는다 (`BudgetFilter`)**: `com.kakao.talk`은 계속 `IGNORED_PACKAGES`(개인 대화 차단)에 두고, `packageName == com.kakao.talk`이면서 **발신자/제목(`title`)이 공식 공과금·고지서 채널 화이트리스트**(`대성에너지`·`한국전력`·`한전`·`도시가스`·`상수도`·`수도요금`·`아파트아이`·`관리비`·`국민건강보험`·`국민연금`)에 해당하고, 금액(`…원`/`₩…`)과 고지·납부 낱말(`요금`·`청구`·`납부`·`자동이체`·`출금`·`결제`·`고지`)이 있을 때만 통과시킵니다. 제목이 친구 이름이면 본문에 금액이 있어도 차단합니다.
- **`청구` 예외**: 기존 `IGNORE_KEYWORDS`의 `청구`가 `이번 달 청구금액 45,200원` 같은 알림톡을 막지 않도록, 공식 알림톡 경로에서는 `청구`만 뺀 차단 목록을 씁니다. `광고`·`이벤트`·`혜택`·`쿠폰`·`비밀번호`·`인증번호` 등은 계속 차단합니다.
- **appName·payload**: `BudgetFilter.appLabel("com.kakao.talk")`이 `"카카오톡"`을 돌려주도록 `ALERT_ONLY_APPS`를 더했습니다(`KNOWN_APPS`와 분리해 `isPaymentApp`은 여전히 false). `BudgetNotificationListener.resolveAppName`도 이 이름을 쓰고, 전달 payload에는 `appName = "카카오톡"`, `title = 알림톡 채널명`, `text = 알림톡 본문`, `package = com.kakao.talk`이 그대로 담깁니다.
- **시험 (`BudgetFilterTest`·`BudgetPayloadTest`)**: 대성에너지 청구금액 통과, 일반 친구 대화 차단, 공식 채널의 광고·인증번호·쿠폰 차단, 금액·고지 낱말 누락 차단, `appLabel`·`isPaymentApp` 분리와 payload 채널명 유지를 확인합니다.
- **버전**: `versionName 5.0.2` / `versionCode 54`, `User-Agent` `Linkong/5.0.2 (Android)`, 설정 화면 하단 표기 `v5.0.2`.

## v5.0.1 변경 (versionCode 53) — 가계부 탭 하단 탭바 · 인셋 수정

가계부 탭에서만 앱 하단 탭 다섯(홈허브·업무판·GEMS·가계부·설정)이 사라지고, 웹의 하단 4탭바(요약·내역·고정비·목표·메뉴)가 시스템 제스처 바에 잘리던 레이아웃 문제를 고친 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **원인**: v5.0.0에서 `budgetPanel`을 다른 탭들처럼 `contentHost`(weight 1) 안에 넣지 않고, 그 바깥 `mainRoot` 세로 LinearLayout의 `layout_height=match_parent` 자식으로 두었습니다. 그래서 가계부 탭을 열면 `budgetPanel`이 헤더 아래부터 창 끝까지 높이를 다 차지하고 그 뒤에 놓인 `tabBar`(58dp)가 화면 밖으로 밀렸으며, `budgetPanel`의 WebView도 창 끝을 넘어가 웹 하단 탭바가 제스처 바 아래로 잘렸습니다.
- **수정 (`activity_main.xml`)**: `budgetPanel`을 `contentHost` 안으로 옮겨 다른 네 패널과 같은 자리를 쓰게 했습니다. 이제 `contentHost`는 `tabBar` 위에서 끝나고 WebView도 `tabBar` 바로 위까지만 차지해, 웹 하단 탭바가 제스처 바에 걸리지 않습니다.
- **회귀 시험 (`LayoutStructureTest`)**: `activity_main.xml`에서 다섯 패널이 모두 `contentHost`의 바로 아래 자식이고 `tabBar`는 그 아래 형제로 남는지 확인합니다.
- **버전**: `versionName 5.0.1` / `versionCode 53`, `User-Agent` `Linkong/5.0.1 (Android)`.

## v5.0.0 변경 (versionCode 52) — 「금콩」 리브랜딩 · 「태리 가계부」 통합

앱 이름을 **금콩**으로 바꾸고, 규리 님과 함께 쓰는 가계부 「태리 가계부」(`TAEKYEONG0425/Taeri_budget`)를 한 앱 안에 들인 빌드입니다. `applicationId("com.taekyeong.phonelink")`와 고정 서명(`KEYSTORE_*`, `CN=Linkong`) 설정은 그대로라 기존 앱 위에 덮어쓰기 설치됩니다.

- **리브랜딩**: `app_name`·서비스 라벨·위젯(`금콩 위젯`)·호출어(`금콩아`)·알림·상태 문구 등 사용자에게 보이는 `링콩` 표기를 모두 `금콩`으로 바꿨습니다. 클래스·패키지·저장소 식별자(`LinkongApp`, `LinkongVersion`, `linkong_widget_info` 등)와 API 키·열쇠 이름은 그대로 둡니다. 호출어 판별(`WakeWord`)은 `금콩아` 계열(금공아·김콩아·김공아·금고아·금코아·긍콩아·궁콩아·근콩아·금광아)을 받고 옛 `링콩아` 계열은 더 이상 깨우지 않습니다.
- **버전**: `versionName 5.0.0` / `versionCode 52`, `User-Agent` 도 `Linkong/5.0.0 (Android)` (식별자는 호환을 위해 Linkong 유지).
- **아이콘**: 흰 배경(`#FFFFFF`) 위에 노란 고리를 쓴 금콩 아기 얼굴 일러스트로 교체. adaptive icon foreground(108dp)는 안전 영역(지름 66dp) 안에 얼굴과 고리가 잘리지 않게 배치하고 `mipmap-mdpi`~`xxxhdpi`의 `ic_launcher.png`·`ic_launcher_round.png`(원형 마스크)·`ic_launcher_foreground.png`를 모두 새로 만들었습니다.
- **가계부 탭 (`BudgetTab`)**: 하단 탭에 `🍊 가계부`를 더했습니다. 기본 주소 `https://budget.168-110-12-217.sslip.io`를 WebView로 열고, 위 얇은 줄에 알림 권한·전송 대기·새로고침·`⚙ 가계부 설정`을 둡니다. `Taeri_budget` 웹앱은 PIN 로그인 쿠키(`taeri_session`, HttpOnly)로 화면 인증을 하고 `BUDGET_TOKEN`은 API의 `Authorization: Bearer` 헤더로만 받으므로, 화면은 PIN 쿠키(처음 한 번 입력하면 기억)를 쓰게 두고 앱이 심는 문서 시작 스크립트(`androidx.webkit`의 `WebViewCompat.addDocumentStartJavaScript`)가 **같은 origin의 `/api/…` 요청 `fetch`·XHR에만** Bearer 헤더를 붙입니다. CSV 업로드 파일 선택(`onShowFileChooser`)과 JSON 내보내기 다운로드(쿠키·Bearer 헤더 포함)도 지원합니다.
- **가계부 설정 (`BudgetSettingsDialog`)**: 서버 주소·`BUDGET_TOKEN`·기본 소유자(태경/규리/공동)·결제 알림 접근 권한 상태와 시스템 설정 열기·서버 연결 확인·테스트 알림(dryRun)·전송 대기 재전송·최근 감지/전송 기록 10건. 설정은 `phone_link_prefs`에 `budget_` 접두사로만 저장하고 토큰 값은 로그·화면·저장소에 남기지 않습니다.
- **결제 알림 수집 (`BudgetNotificationListener`)**: `Taeri_budget/android`의 `PaymentNotificationListener`·`PaymentFilter`·`PendingQueue`·`IngestClient`·`IngestLog`·`NotificationPipeline`·`NotificationAccess`를 `Budget*` 이름으로 옮겨 `NotificationListenerService`로 등록했습니다. 카드사·간편결제·은행 앱의 결제 알림만 골라(메신저·광고·취소·한도 안내 제외) 서버 `/api/ingest/notification`으로 보내고, 오프라인에서도 100건까지 폰에 쌓아 두었다가 앱을 열거나 다음 알림이 오면 재전송합니다.
- **FinanceGuard 분리**: 금융 앱 화면 읽기·누르기를 막는 `FinanceGuard.kt`는 손대지 않았습니다. 결제 ‘알림’ 읽기는 접근성 서비스가 아닌 별도 `NotificationListenerService`라 화면 조작 차단과 충돌하지 않습니다(`FinanceGuardBudgetTest`로 확인).
- **검증**: `:app:testDebugUnitTest` 635개(1 skipped, failures 0), `:app:lintDebug` 0 errors, `:app:assembleDebug` 통과. 가계부 단위 테스트는 `BudgetSettingsTest`·`BudgetWebTest`·`BudgetFilterTest`·`BudgetQueueTest`·`BudgetPayloadTest`·`BudgetIngestLogTest`·`BudgetIngestClientTest`·`FinanceGuardBudgetTest`를 더했습니다.

## v4.9.4 변경 (versionCode 51) — GEMS 원격 연결 상태 · 실거래 8상태 · 제어 안전장치

`GET /api/gems/snapshot`·`POST /api/gems/control` 계약은 그대로 두고, GEMS 탭 맨 위에 원격 상태를 요약하고 연결 장애 때의 표시·버튼 판정을 보강한 빌드입니다. 실거래 켜기·끄기는 여전히 사용자가 확인 다이얼로그를 거쳐 누를 때만 전용 토큰(`GEMS_CONTROL_TOKEN`)으로 보냅니다.

- **원격 상태 요약 카드 (`GemsHome.remoteSummary`)**: GEMS 탭 맨 위에서 실거래 상태 · 다음 자동 시작 날짜와 시각 · PC 연결 상태(오라클·PC 자료) · 원격 제어 가능 여부 · 마지막 자료 갱신 시각 · 매수 차단 사유를 한눈에 봅니다. 설정의 「연결 상태」에도 자료 조회 연결과 실거래 제어 연결을 나눠 원인·마지막 정상 시각·인증 상태를 적습니다.
- **실거래 8상태 구분**: 꺼짐 · 예약 대기 · 시작 중 · 가동 중 · 시작 실패 · 정지 중 · 긴급정지 · 연결 끊김 및 상태 확인 필요. PC 가 `runner=OFF`, `live=false`, `start_pending=false`, `next_start_at=2026-12-21T08:00:00+09:00` 을 보내면 **`12월 21일 월요일 08시 자동 시작 예약 대기`** 로 그대로 표시합니다(`GemsStatus.reservedLabel`).
- **자료 조회 연결과 제어 연결 분리 (`GemsLink`)**: 오라클 연결 · PC 자료(스냅샷 업로드) 신선도 · 집 PC 원격 제어 게이트웨이 연결 · 제어 인증을 따로 계산합니다. 현재 중계 응답에 게이트웨이 상태 전용 필드가 없으면 `미확인`으로 두고, 중계가 `meta.gateway`(또는 `gateway`·`meta.pc_gateway`)를 보내면 그 값(`reachable`/`status`, `auth_ok`/`auth`, `error`/`code`, `checkedAt`, `lastOkAt`)을 읽습니다. **PC 연결이 끊겼다고 실거래를 꺼짐으로 표시하지 않습니다.**
- **제어 버튼 안전장치**: 예약 대기·시작 중에는 중복 켜기를 막고(버튼 잠금), 가동 중에는 끄기, 시작 실패는 `stage`·`alerts`·`blockers`의 구체 사유를 표시합니다. 연결 장애(오라클 또는 게이트웨이 끊김) 동안에는 상태 조회만 15초 자동 재시도하고 켜기·끄기 요청은 자동으로 다시 보내지 않습니다. 연결이 복구되면 실제 PC 상태를 다시 읽어 화면을 갱신합니다.
- **원격 제어 인증 상태**: 전용 제어 토큰이 없거나 조회·분석 토큰과 같은지, 마지막 실제 제어 응답이 인증 거절(401/403·`gems_upstream_auth` 등)이었는지 보여 줍니다 — 토큰 값은 저장·로그에 남기지 않습니다.
- **버전·UA**: `versionName 4.9.4` / `versionCode 51`, `User-Agent` 도 `Linkong/4.9.4 (Android)`

## v4.9.2 변경 (versionCode 49) — 매수 진행·가격 보류·판단별 사후 변화

`gems-quant` `pc/entry-repair-20261217`(`operator_console/relay.py` `entry_fields()`)가 중계에 더한 칸을 GEMS 탭에 붙였다.

- **매수 진행 (`system.buy_progress` + `buy_progress_at`)**: 홈 「자금」 아래 카드. 종목명·기호·기준일·시간대(`PRE`/`INTRADAY`)·개별 점수(GPT·Gemini·태콩)·합의 점수·판단 상태·진입 목록 포함 여부·진행/차단 사유·매수 구간·예상 1차/총 수량·기준가와 근거(`TRADE`/`PLAN_HIGH`)를 보여 준다. `qty_status=ESTIMATE` 는 0주도 그대로, `UNKNOWN`·`NOT_APPLICABLE` 은 수량 대신 사유를 적는다. **예상 수량은 확정 주문량이 아니고, 진입 목록 포함도 주문·체결이 아니다.**
- **가격 보류 (`performance.price_watch`)**: 분석 탭 카드. `max_low`·`min_high` 를 정렬해 매수 구간으로 만들지 않고 두 값을 그대로 보류 사유와 함께 적는다(하단 최댓값 ≥ 상단 최솟값이면 `공통 가격 없음`).
- **판단별 사후 변화 (`performance.price_followup`)**: 분석 탭 카드. 판단별 `outcome` 과 포착가 → 다음 거래일 종가(`later_day`·`later_price`), `change_krw`·`change_pct` 를 적고 미확정은 `—` 로 둔다. 실제 체결 손익과 분리한다.
- **후보 `chase_cap`(절대상한)**: 종목 상세의 AI 판단·매매 계획에 모델별 절대상한을 선호 구간(`trade_plan`)과 따로 적는다. `plan_rules.first_percent` 는 서버 값만 쓰고 50% 를 고정값으로 넣지 않는다.
- **같은 종목의 장전·장중 판단 구분**: 세 목록을 `review_id` 로 잇고 `day`·`phase`·판단 ID(앞 10자)를 함께 적어 `PRE`/`INTRADAY` 를 덮어쓰지 않는다.
- **미수신과 0건 구분**: `null`(키 없음·null)은 `미수신 · 수신 대기`, `[]` 은 `0건(정상 응답)` 으로 적는다. 값은 추정하지 않는다.
- **부분 전송 병합 (`GemsMerge`)**: `system.buy_progress`·`buy_progress_at` 과 `performance.price_watch`·`price_followup` 이 이번 응답에 없거나 `null` 이어도 직전 값을 남기고 카드에 `이전에 받은 값` 을 적는다. 빈 배열은 그대로 0건이다.

## v4.8.1 변경 (versionCode 41) — GEMS 검색 이력 · 전체 검색 결과 · 유료 분석 구분
`docs/GEMS_SEARCH_LOG_KO.md` 규격을 앱에 반영했습니다. 여전히 **보기만** 하고, 주문·취소·검토 제출로 이어지는 버튼은 두지 않았습니다.

- **종가 검색 전체 결과**: `searchers.closing_scan` 의 `close` 행(`[코드, 종가, 거래량, 대금, 포착 비트, 관측 시각, 이유]`)을 전부 보여 줍니다 — 기존 `closing_candidates`(유효 후보)만 보이던 문제를 없앴습니다. 1~5호 비트(1·2·4·8·16)로 검색기별·중복(2·3·5개 이상) 조회, `shortlist`(최종 압축 후보)와 `excluded`(제일 먼저 적용된 제외 사유) 구분
- **장중 누적 포착**: `search_history.session` 의 `hits`(`[코드, 거래소, 최초, 최근, 최초가, 관측가, 대금, 최근 비트, 관측 횟수, 누적 비트]`), 6호 단독 뉴스(`news`), AI 판단 이력(`reviews`)을 종목·검색기로 조회
- **지금 장중**: `system.system.live_scan` 의 `rows` 와 `ttl`(90초)·`authority` — 관측 시각이 `ttl` 을 넘으면 `이전 관측(실시간 아님)` 으로 구분
- **AI 점수와 합의 구분**: GPT·Gemini·태콩의 개별 점수·근거·매매 계획을 각각 보여 주고, `phase=close_opinion` 은 **개별 응답**이라 합의로 세지 않습니다
- **전체 포착 ↔ 유료 분석 대상**: `system.system.funnel` 의 `daily_hits`·`recent`·`matched`·`dispatched`·`analysis_limit`·`rejected[]`
- **압축 목록**: `{"encoding":"zlib+base64","bytes":N,"data":"…"}` 를 Base64 → zlib 순서로 풀고 `bytes` 를 검증합니다. 길이 상한·중첩 오류를 검사하고 실패하면 빈 목록이 아니라 **자료 확인 필요**로 남깁니다
- **상태 구분**: `검색 결과 0개` / `자료 확인 필요` / `대조 대기` / `유료 분석 한도 도달` / `이전 응답(블록 없음)`
- **날짜별 조회**: 오라클 `GET /api/gems/scan-days`·`GET /api/gems/scan-log/{day}/{group}`(경로·질의 두 모양) → 없으면 PC 사설 `GET /api/v1/swing/scan-days`·`scan-log/{day}/{group}?offset=&limit=`(최대 250). 둘 다 없으면 그 사실을 그대로 보여 줍니다
- **검증**: `testDebugUnitTest` 516개(신규 `GemsScanTest` 23개) · `lintDebug` 0 errors · `assembleDebug` 통과. 실제 오라클 스냅샷(2026-12-15 17:48 KST)으로 `closing_scan` 2,879행(포착 1,162) · `session` 266건/뉴스 141/AI 109/제외 344 · `funnel` 10/10(한도 도달) 파싱 확인

## v4.7.3 변경 (versionCode 38) — GEMS 시장 차트(지수·환율) · 종목 종가 · 일별 실현손익
GEMS 화면에 **시장 차트**를 붙였습니다. 여전히 **보기만** 하고, 주문·계좌 권한은 늘지 않습니다. 시세는 네이버페이 증권의 공개 응답만 읽습니다.

- **시장 요약 카드**: `운용 현황` 맨 위에 코스피·코스닥·달러를 한 줄로(값·등락률·기준일·최근 10일 미니선) 보여 주고, 누르면 시장 차트로 넘어갑니다
- **시장 차트 메뉴**: PC 메뉴 순서를 지켜 `운용 현황` 바로 다음에 들어갔습니다. **코스피·코스닥·S&P 500·나스닥 종합**과 **미국 달러·일본 엔(100엔)·유로·중국 위안**을 `주요 지수`/`원화 환율` 탭으로 나눠 보여 줍니다
- **기간과 터치 조회**: 최근 **5일·10일·30일** 전환, 차트를 누르거나 끌면 그 날짜의 값이 위에 뜹니다(휴장일은 메우지 않습니다)
- **종목 종가 차트**: 장중·종가 검색 후보 카드에 오라클 스냅샷의 `last_closes` 최근 5일을 선으로 그립니다(유효한 값 2개 이상일 때만)
- **일별 실현손익 그래프**: `수익률 분석` 위에 `performance.by_day`의 `net_realized`/`pnl`을 막대그래프로 그립니다(금액이 확인된 날 2일 이상일 때만, 없는 손익을 0원으로 만들지 않습니다)
- **실패할 때 지어내지 않음**: 조회가 실패하면 `조회 실패` 또는 `갱신 실패 · 이전 조회값 표시`만 적고 **임의의 가격이나 가짜 차트를 그리지 않습니다**. 최근 성공값은 5분, 수동 새로고침은 5초 간격
- **운용 현황과 섞이지 않게**: 시장 카드가 시세를 다시 그릴 때 **자기 자리만** 다시 그립니다 — 옆의 운용 현황 카드는 그대로 남습니다
- **버전·UA**: `versionName 4.7.3` / `versionCode 38`, `User-Agent` 도 `Linkong/4.7.3 (Android)`

## v4.7.2 변경 (versionCode 37) — GEMS 탭 진입 크래시 긴급 수정 · 안 튕기는 방어막
v4.7.1 을 실기기에 올리면 **GEMS 탭에 들어서자마자 앱이 튕겼습니다**. 원인과 수정, 그리고 같은 일이 다시는 앱 전체를 죽이지 않게 두른 방어막입니다. 화면·기능은 v4.7.1 그대로입니다.

- **크래시 원인**: `GemsPanel.renderOverview()` 의 1~6호 호기 줄이 `titleRow(activity, …, toneColor(...))` 로 **색 값(ColorInt, `0xff64748b`)** 을 색 **리소스 ID** 자리에 넘겼고, `titleRow` 안의 `ContextCompat.getColor()` 가 그 숫자를 리소스로 찾다가 `android.content.res.Resources$NotFoundException: Resource ID #0xff64748b` 로 죽었습니다. 호기 상태가 `OK`·`WARN`·`BAD` 가 아닌 값(예: `UNAVAILABLE`/`UNKNOWN` → `MUTED`)일 때마다 재현됩니다
- **수정**: `titleRow` 가 이제 **색 값**을 받습니다. 옛 호출처럼 `R.color.*` 리소스 ID 가 들어와도 `asColorValue()` 가 앱 리소스(`0x7f…`)·안드로이드 리소스(`0x01…`)만 풀어 쓰고 나머지는 색 값 그대로 쓰므로, **어느 쪽을 넘겨도 예외가 나지 않습니다**. 호기 줄은 의도를 드러내는 `titleRowColor()` 로 바꿨습니다
- **안 튕기는 방어막 (`GemsPanel.guard`)**: 메뉴 막대·상태줄·본문 각 메뉴(운용 현황/장중/종가/기록/일지/수익률/검색기/계좌/연결/뉴스/설정)·꼬리말을 **구역마다 `try/catch (Throwable)`** 로 감싸, 한 구역이 터져도 앱은 살아 있고 그 자리에 `⚠ … 를 그리지 못했습니다` 카드(예외 클래스·메시지)가 남습니다. 사유는 `CrashCatcher` 에도 기록됩니다
- **같이 막은 길**: `refresh()` 의 백그라운드→UI 콜백(화면이 닫혔으면 그리지 않음), `Prefs.setGemsSyncAt`, `bind()`, `openSettings()`, `openConsensus()`, `handoff()`/`handoffNews()`, `MainActivity.applyGemsHeader()`·`Tab.GEMS` 진입·↻ 버튼도 모두 감쌌습니다. 실패 카드 자체가 터지면 배경·리소스 없이 글자만 붙이는 2차 방어가 있습니다
- **작은 수정**: 종목 카드 부제의 `INTRADAY`/`CLOSING` 을 `장중`/`종가` 로(v4.7.1 에서 못 올린 1줄)
- **버전·UA**: `versionName 4.7.2` / `versionCode 37`, `User-Agent` 도 `Linkong/4.7.2 (Android)`

## v4.7.1 변경 (versionCode 36) — 실제 스냅샷 키 규격 · GEMS UI 전면 개선 · `Gems` 방 연동
v4.7.0 이 화면에 값이 비어 보이던 원인은 **파서가 목록을 `items` 키로만 기대한 것**이었습니다. 집 PC 가 실제로 올리는 키 이름 그대로 열 개 섹션을 모두 읽고, GEMS 화면을 폴드7에서 읽고 누르기 쉽게 다시 짠 빌드입니다. 여전히 **보기만** 합니다.

- **실제 `/api/gems/snapshot` 키 규격 (`GemsJson`)**: `news.articles[]`, `search_history.rows[]`(`count`·`day`·`qualified`·`searcher`·`time`·`kind`), `journal.entries[]`, `searchers.list[]`(`no`·`name`·`enabled`·`last_run`), `connections.brokers[]`+`sources[]`, `performance.by_day[]`+`summary{}`, `closing_candidates.candidates[]`·`intraday_candidates.candidates[]`(`price`·`rank_score`·`state`·`mode`·`found_at`·`searchers`·`models`), `system.system{}`+`units[]`(`no`·`name`·`enabled`·`runner`·`holdings`·`filled_shares`·`pending`·`last_decision`)+`capital{}`, `account.account{}`+`positions/orders/fills` 를 읽는다. 예전 `items` 모양도 그대로 읽는다(하위 호환). 목록이 왔는데 `status` 가 없으면 `UNKNOWN` 이 아니라 `OK` 로 본다 — 값을 버린 것처럼 보이지 않게
- **3인 합산 (`GemsConsensus.merge`)**: 후보의 `models`(`GEMINI`·`GPT`·`TAEKONG` 각 `score`/`reason`/`basis`)와 오라클 `ai_scores` 의 `태콩` 점수를 한 표로 합쳐 **`3/3` 과 평균**을 낸다. 같은 사람이 양쪽에 있으면 그 종목 회차의 `models` 점수를 쓰고 판정 문구는 점수표 것을 쓰며, 평균은 **들어온 점수만으로** 다시 낸다(0점을 섞지 않는다). 없는 칸은 여전히 `대기`
- **상단 상태바 한 줄**: `● 연결됨 · 최신 MM-dd HH:mm · 실거래 꺼짐` — 연결 상태·최신 수신 시각·실거래 상태를 한 줄로 두고 `⚙` 는 옆 버튼
- **메뉴 탐색**: 대분류 **3탭(모니터링 / 투자 기록 / 관리)** + 그 묶음의 하위 메뉴를 가로 스크롤로. 칩 높이 40dp·좌우 여백 14dp 로 터치 영역을 넓혔다
- **종목 카드 (장중·종가 검색)**: 종목명·코드·현재가(21sp)·등락률·포착 검색기·거래대금·순위점수·`GPT / Gemini / 태콩` 점수 배지·평균 `n/3`·최종 상태(`매수 검토`/`보류`/`제외`, 서버 `state` 글자만 옮김)를 한 장에 담고, 카드를 누르면 3인 근거·매매 계획(적정가·손절·목표가)과 `Gems 방에 묻기`가 열린다(접기/펼치기, 화면을 다시 그리지 않는다). 서버가 계획을 싣지 않으면 `--` 와 그 사실을 적는다
- **폴드7**: 접힘 1열, 펼침(600dp~) 종목 카드 2열·숫자 요약 4열. 글자·여백·버튼 높이(44dp)를 함께 키웠다
- **`Gems` 방(`c3e4dedd`) 기본**: GEMS 종목·뉴스를 넘기면 **`Gems` 방**으로 간다(예전 `[피클방]`·지금 열린 방이 아니다). 설정에서 다른 방 ID 를 넣으면 그 값이 우선하고, 비우면 기본값으로 돌아간다. 기본 방 전송이 실패하면 방 목록에서 한 번 고르게 한다
- **버전·UA**: `versionName 4.7.1` / `versionCode 36`, `User-Agent` 도 `Linkong/4.7.1 (Android)`
- **단위 테스트**: `GemsRealSnapshotTest` 신규 20개(실제 키 규격 열 개 섹션 + 합산 3/3·평균·2/3 대기 + 예전 모양 유지) = **전체 통과**(`gradle testDebugUnitTest`), `lintDebug` 0 error

## v4.7.0 변경 (versionCode 35) — 오라클 중계 · PC 메뉴 아홉 개 · 3인 합의(태콩)
대표님이 폰에서 **Tailscale 을 켜지 않고** GEMS 현황을 보도록, 읽는 길의 기본을 **오라클 중계**로 바꾸고 PC 화면(2026-12-15 캡처)의 왼쪽 메뉴를 그대로 옮긴 빌드입니다. 여전히 **보기만** 합니다 — 주문·긴급정지 요청은 보내지 않고, 보낸 것처럼 보이는 버튼도 두지 않았습니다.

- **읽는 길 둘 (`Prefs.gemsSource`, 설정에서 전환)**: ① **오라클 중계**(기본) `GET https://168-110-12-217.sslip.io/api/gems/snapshot` — 집 PC 가 현황만 올리고 폰은 그것을 읽는다 ② **PC 게이트웨이 직접** — v4.6.0 그대로, 주소(Tailscale)만 바꾸면 호환 유지. 중계 주소는 `Prefs.gemsRelayBase`(기본 `https://168-110-12-217.sslip.io`), 열쇠는 `Prefs.gemsRelayToken`(`GEMS_RELAY_TOKEN`)
- **중계 계약 (`GemsJson.relay`·`GemsJson.read`)**: `sections` 아홉 개(`system`·`closing_candidates`·`search_history`·`journal`·`performance`·`searchers`·`account`·`connections`·`news`)와 `meta.sections`/`meta.missing`, `ai_scores.consensus[]`(참가자별 점수)를 읽는다. `sections.system.system`·`sections.account.orders` 처럼 한 겹 더 들어간 값도 열고, 같은 목록이 `[…]` 로 오든 `{items:[…]}` 로 오든 읽는다. **없는 섹션은 0 이나 빈 목록이 아니라 `missing` 으로 남겨** 화면이 「대기」로 보여 준다. 모르는 섹션은 버리지 않는다
- **메뉴 열 개 + 운용 설정 (`GemsPanel`)**: PC 왼쪽 목록 그대로 — 모니터링 `운용 현황`·**`장중 검색`**·`종가 검색`·`검색 기록`, 투자 기록 `매매일지`·`수익률 분석`, 관리 `검색기 관리`·`계좌·체결`·`연결 상태`·`뉴스·공시`, 그리고 `운용 설정`. 위쪽 칩 줄을 옆으로 넘겨 고르고, 지금 메뉴는 파란 알약으로 보인다. 폴드7 접힘(2열)·펼침(4열)에서 숫자 카드가 반쪽만 차지 않게 열 수를 화면 너비로 정하고, 접고 펴면(`onConfigurationChanged`) GEMS 화면도 다시 그린다
- **장중 검색 (`GemsJson.intraday`, v4.7.0)**: 장중 검색기(1~6호)에 걸린 종목을 종목명·코드 · 포착 검색기 · 포착 시각 · 현재가/등락률 · 거래대금 · 3인 합의 점수와 함께 보여 준다. 집 PC 가 어떤 모양으로 올려도 찾는다 — ① `sections.intraday_candidates` ② `sections.closing_candidates.intraday` ③ `closing_candidates.items` 중 `session/type == intraday` ④ `search_history` 의 장중 줄 ⑤ 납작한 스냅샷의 `intraday_candidates`. 어디에도 아직 없으면 **`장중 검색기 포착 대기 중`** 으로 보여 주고 0건으로 지어내지 않는다
- **운용 현황**: 실거래 켜짐/꺼짐·예약·긴급정지(`halt_latched`, `null` 은 '모른다') · 장 시간대(NXT 오전·KRX 정규·NXT 야간) · 숫자 카드(초기 운용 상향·매수 여력·손실한도·누적 비용, 없으면 `--`) · 1~6호 표(보유·누적 체결·미체결·오늘 실현손익·최근 판단·차단 이유). PC 표의 `공통 실행기(승인 확인)` 열은 서버가 보내지 않아 생략한다고 화면에 적었다
- **종가 검색**: 후보마다 검색기·구분·신호·관측 시각과 **3인 합의 점수(평균·n/3)**, `근거`·`3인 합의`·`금콩에 묻기` 세 버튼. 중계에는 종목별 `evidence` 경로가 아직 없어, 근거 창은 후보·점수·근거 글을 그대로 보여 주고 그 사실을 함께 적는다
- **3인 합의 — GPT · Gemini · `태콩` (`GemsConsensus`)**: v4.6.0 의 `금콩` 표기를 대표님 확정대로 **`태콩`** 으로 바로잡았다(`TAEKONG`, 사유 코드 `TAEKONG_JUDGEMENT_NOT_REPORTED_BY_GATEWAY`). v4.6.0 시절 이름(`GEUMKONG`·`GEUM_KONG`·`GOLDKONG`·`금콩`·`PICKLE`)도 같은 칸으로 읽는다. 중계 모드에서는 `ai_scores.consensus[]` 의 참가자 점수를 쓰고(`fromScores`, 단위 `점`), 게이트웨이 모드에서는 예전처럼 `/api/v1/ai/{symbol}`·`/consensus/{symbol}` 을 쓴다(`%`). 점수도 판정도 없는 칸만 `대기`다 — 점수만 온 칸을 '대기'로 뭉개지 않는다
- **검색 기록·매매일지·수익률 분석·검색기 관리·연결 상태**: 중계가 보관한 섹션을 그대로 읽는다. 게이트웨이 직접 모드에서는 이 다섯 메뉴의 조회 경로가 아직 없어 「경로 없음 · 설정에서 오라클 중계로 바꾸면 보입니다」로 안내한다(없는 값을 만들지 않는다)
- **연결 상태**: 읽는 경로·주소·열쇠 유무·마지막 확인·집 PC 올림 시각·중계 판·올린 곳, 메뉴별 수신 여부(받음/안 옴 + 시각), PC 가 알려 준 연결 목록
- **운용 설정 시트**: 오라클 중계 스위치 · 중계 주소 · 중계 열쇠 · PC 게이트웨이 주소 · 게이트웨이 토큰 · 넘길 방 ID. 「연결 확인」은 중계면 스냅샷을 한 번 읽어 **받은 메뉴/아직 안 온 메뉴**를, 게이트웨이면 `/api/v1/health` 를 확인한다
- **값을 만들지 않는 규칙 유지**: 서버가 `null` 이면 `--`, 상태가 `UNAVAILABLE`/`STALE` 이면 `meta.reasons` 를 함께 보여 준다. 새로 고침이 실패해도 지난 값을 지우지 않고 실패 사유를 위에 한 줄로 남긴다. 열쇠는 폰의 SharedPreferences 에만 있고 로그·크래시 기록에 남기지 않는다
- **버전·UA**: `versionName 4.7.0` / `versionCode 35`. `OfficeClient`·`DeskUi`·`OfficeMedia`·`GemsApi` 의 `User-Agent` 를 `Linkong/4.7.0 (Android)` 로 맞췄다. 고정 키스토어(`O=Taekyeong, CN=Linkong`) 워크플로(`build-apk.yml`)는 손대지 않았다
- **단위 테스트**: `GemsRelayTest` 신규 20개(중계 계약·메뉴 파서·missing·점수표·장중 검색 다섯 모양·주소 기본값) + `GemsConsensusTest` 에 중계 점수표·옛 이름 테스트 추가 = **422개 전부 통과**(`gradle testDebugUnitTest`), `assembleDebug` 통과
- **확인 필요**: 오라클 서버 배포(`GEMS_RELAY_TOKEN` 설정 + 재시작)와 집 PC 의 스냅샷 올리기(코덱스 작업)가 끝나야 실제 값이 들어온다. 실기기에서 「연결 확인」으로 `받은 메뉴`가 보이는지 확인해야 한다

## v4.6.0 변경 (versionCode 34) — GEMS 탭 · 3인 합의(GPT·Gemini·금콩) · 링콩에 넘기기
`gems-quant` 의 모바일 게이트웨이(`mobile_gateway/`, READ-ONLY)를 폰에서 보고, 종목·근거를 링콩 워크스페이스(노르 방)로 넘겨 판단을 요청하는 빌드입니다. 앱은 **GET 만** 합니다 — 주문·정지 요청은 보내지 않습니다.

- **GEMS 탭 (`GemsPanel`, `activity_main.xml`)**: 하단 탭 넷째. 위에서부터 게이트웨이 상태 → 긴급정지 → 자금 → 보유 포지션 → 1~6호 호기 → 검색 후보 → 뉴스 → 주문·체결 → GEMS 설정. 우상단 `↻`(다시 읽기)·`⚙`(설정 시트)
- **읽는 경로 (계약 그대로)**: `GET /api/v1/capital`(운용한도·투입·미체결 예약·사용가능·오늘/누적 실현손익·`cost_contract_status`) · `/positions` · `/units`(1~6호+공동·미분류) · `/candidates` · `/evidence/{ref}` · `/ai/{symbol}` · `/consensus/{symbol}` · `/news` · `/orders` · `/fills` · `/stop-only/status`. 후보·포지션 화면에는 `account` 응답의 `holdings_count`/`gems_open_positions`도 함께 쓴다
- **게이트웨이 주소·토큰 (`Prefs.gemsBase`·`gemsToken`)**: 기본 `https://desktop-pe7idh0.taild4f623.ts.net`. 설정 시트에서 주소와 **Bearer 토큰**을 바꿔 저장한다(폰의 SharedPreferences 에만 저장, 저장소·로그·크래시 기록에 남기지 않음). 주소는 **https 만** 받고 개발용 `http://127.0.0.1`/`localhost` 만 예외다 — 토큰이 평문으로 흐르는 주소를 실수로 저장하지 않게 한다. 「연결 확인」은 `/api/v1/health` 한 번
- **값을 만들지 않는 규칙 (`GemsJson`)**: 서버가 `null` 이면 화면은 `--`, 상태가 `UNAVAILABLE`/`STALE` 이면 `meta.reasons` 를 함께 보여 준다. 호기 응답에 없는 호기는 `IDLE`/0 으로 추정하지 않고 `UNIT_NOT_REPORTED` 로 남긴다. 운용한도가 PC 활성 기록의 정책값이면(`SEMANTICS_UNVERIFIED`) 숫자와 함께 **서명 검증은 PC 몫**이라는 문구를 붙인다. 새로 고침이 실패하면 지난 값을 지우지 않고 실패 사유를 위에 한 줄로 남긴다
- **긴급정지 (`/api/v1/stop-only/status`)**: `halt_latched`/`latched_at`/`kill_state`/`full_stop.reason` 표시. **`null` 은 '안 걸림'이 아니라 '모른다'** 로 보여 준다(실거래 상태를 가동으로 추정하지 않는다). 「긴급정지 제어」 버튼은 제어 자리만 연다
- **3인 합의 — GPT · Gemini · 금콩 (`GemsConsensus`)**: 태경 님이 정한 매수 판단 방식이다. 후보마다 `근거` · `3인 합의` · `링콩에 묻기` 세 버튼이 있고, `3인 합의`는 `Gemini: 매수 · 점수 72%` / `GPT: 보류 · 점수 61%` / **`금콩: 대기 (아직 받지 못함)`** 세 줄과 합의 문장(`3인 합의 · 매수 (3/3)` / `3인 합의 대기 · 금콩 미수신 (지금까지 매수 1 · 보류 1)` / `의견 갈림 · 매수 1 · 보류 2`)을 한 화면에 보여 준다. **금콩 칸은 0점·보류로 채우지 않고 '대기'로 남기며**, 사유에 `GEUMKONG_JUDGEMENT_NOT_REPORTED_BY_GATEWAY` 를 붙인다
- **금콩 판단 받을 자리 (앱 수정 없이)**: 게이트웨이가 아래 어느 모양으로 내려보내도 읽는다 — `consensus.members[]`(`id`/`member`/`provider`/`model`/`voter`/`name`, 값 `GEUMKONG`·`GEUM_KONG`·`금콩`·`PICKLE`), `consensus.votes{}`, 최상위 `geumkong`/`geum_kong` 블록. 판단은 `verdict`/`entry_action`, 점수는 `confidence`/`score`, 근거는 `reason_codes`/`reasons`/`note` 로 받는다. 모르는 주체 이름은 무시하고 세 칸(Gemini·GPT·금콩)만 그린다
- **제어 API 어댑터 자리 (`GemsControl`)**: 주문 `POST /api/v1/orders` · 정지 `POST /api/v1/stop`(제안), 자격은 **읽기 토큰과 다른 제어 토큰**(`Prefs.gemsControlToken`), 스위치 `Prefs.gemsControlOn`(기본 꺼짐). 지금은 스위치·토큰을 다 채워도 `GATEWAY_CONTROL_API_NOT_OPEN` 으로 **읽기 전용**이고, 버튼은 "요청을 보내지 않았습니다 / 막는 사유 / 준비된 경로 / 읽기 토큰은 403 `READ_TOKEN_CANNOT_AUTHORIZE_STOP`" 만 안내한다. 서버가 제어 경로를 열면 `GemsControl.status` 한 곳을 바꿔 연결한다
- **링콩에 넘기기 (`MainActivity.sendGemsHandoff`)**: 종목·뉴스의 「링콩에 묻기」를 한 번 누르면 `GemsJson.briefCandidate`/`briefNews` 가 만든 글(종목·검색기·lane·신호·관측 시각·후보 ID·호기 상태·자금 한도/투입/예약/사용가능 + "주문은 PC에서")을 **노르 방**에 주인 열쇠로 보낸다(`OfficeClient.sendRoom`). 방은 GEMS 설정의 방 ID → 워크스페이스 기본 방 순서이고, 둘 다 없으면 방 목록에서 한 번 고르게 하고 그 방을 기억한다(주인이 어느 방인지 모르는 상태에서 임의의 방에 쓰지 않는다)
- **설정 시트**: 주소 · Bearer 토큰 · 제어 준비 스위치 · 제어 토큰 · 넘길 방 ID. 토큰 칸은 `textPassword`
- **버전·UA**: `versionName 4.6.0` / `versionCode 34`(v4.5.1 의 33 + 1). 비서실(`OfficeClient`)·데스크(`DeskUi`)·미디어(`OfficeMedia`)·GEMS(`GemsApi`) 의 `User-Agent` 를 `Linkong/4.6.0 (Android)` 하나로 맞췄다
- **단위 테스트**: `GemsJsonTest` 18 · `GemsConsensusTest` 9 · `GemsControlTest` 6 = **신규 33개**, 기존과 함께 **400개 전부 통과**(`gradle testDebugUnitTest`), `assembleDebug` 통과
- **확인 필요**: 실제 PC 게이트웨이와의 통신은 이 저장소 체크아웃만으로 검증할 수 없다. 기본 주소(`desktop-pe7idh0.taild4f623.ts.net`)는 예전에 폰에서 닿지 않던 Tailscale 이름이라, 실기기에서 「연결 확인」으로 확인해야 한다

## v4.5.1 변경 (versionCode 33) — 전체 점검 · 끊김 보완
`v4.5.0`(PR #20)을 `main`에 합친 뒤 앱 전체를 한 번 훑고, 손에 잡히는 것만 고친 빌드입니다.

- **버전·UA**: `versionName 4.5.1` / `versionCode 33`. 비서실(`OfficeClient`)·데스크(`DeskUi`)가 보내는 `User-Agent`가 각각 `Linkong/4.1.0`·`Linkong/4.4.3`에 멈춰 있어 `Linkong/4.5.1 (Android)` 하나로 맞췄다. 설정 화면 아래 버전 표기도 `v4.5.1`
- **그리기 가속 명시**: `AndroidManifest`의 `<application>`에 `android:hardwareAccelerated="true"`를 적어 두었다(기본값이지만 기기·롬에 따라 꺼지는 경우를 막는다)
- **하단 탭 높이 감시 안전**: `applyTabBar`가 화면을 다 찾기 전(`viewsReady == false`)에 불리면 `tabBar`(lateinit) 접근으로 조용한 크래시 기록이 남았다 — 그때는 그냥 돌아간다
- **설정 I/O**: `Prefs.setOfficeWeb`의 `commit()`(디스크 동기 쓰기)을 `apply()`로 바꿔 화면 스레드에서 디스크를 기다리지 않는다. `pet_web_tried`의 `commit()`은 **일부러 남겼다** — 펫 WebView를 만들기 직전에 표시를 확실히 남겨야 다음 시작에서 "3D를 못 그리는 기기"를 알아낸다
- **점검 결과 (고칠 것 없음)**: 홈허브 주소(`https://home.168-110-12-217.sslip.io`)·비서실 기본 주소(`https://taekyeong-office.xorud8584000.workers.dev`) 정상, 탭 전환 시 `WebView.reload()` 없음(`loadHomehub`의 `loadedUrl` 가드), 한도 게이지 참가자(금콩·태콩·귤콩·쿵·콩)와 「@태경님」 알림 경로 정상, StayOps·해밀 주소는 링콩에 없음(해당 없음)

## v4.5.0 변경 (versionCode 32) — 「링콩아」 · 마이크 양보 · 탭 숨김 · 「@태경님」 알림 · 웹 음성 다리
대표님 지시(12-12): **"링콩 5가지 일괄 업데이트"**. `v4.4.10`(versionCode 31)에서 이어지는 빌드입니다.

- **1. 호출어 「금콩아」 → 「링콩아」**: `WakeWord.DISPLAY`와 인정 발음 목록을 링콩 계열로 바꿨다(`링콩아·링콩이·링콩야·링공아·린콩아·린공아·닝콩아·잉콩아·잉공아·링고아·링코아·링광아·링꽁아·링콩`). 예전 「금콩…」 계열은 **더 이상 깨우지 않는다** — 「금콩」은 방 안의 동료 이름이라, 그 말에 폰이 대답하면 오작동이다. 설정 스위치 문구·토스트·알림·위젯(`WidgetText.status`)·문서를 모두 `WakeWord.DISPLAY` 하나로 맞췄다
- **2. 홈허브 마이크 양보 (`MicYield`)**: 마이크 점유표(순수 Kotlin, 시계를 인자로 받음)와 `WakeWordService`의 `MODE_YIELD`를 더했다. 웹이 `getUserMedia` 오디오 권한을 받거나 `LinkongVoice.micStart()`를 부르면 서비스가 인식기를 `destroy`하고 물러나고, `micStop()`·페이지 이동(`onPageStarted`)·임차 만료(90초, 최대 10분)로 풀리면 원래 하던 일(상시 대기/한 번 듣기)로 돌아간다. 알림은 `홈허브가 마이크를 쓰는 중 · 끝나면 다시 들어요`로 바뀐다
- **3. 키보드가 올라오면 하단 탭(58dp) 숨김**: `ChatKeyboard.hideTabBar(workspace, imeUp)` + `MainActivity.onRootResized`(뿌리 `mainRoot`의 높이 변화, 문턱 96dp). 워크스페이스·대화방에서 키보드가 올라와 있으면 `@id/tabBar`를 `GONE`으로, 내려가면 다시 `VISIBLE`. 회전·펼침(`onConfigurationChanged`)에서는 키보드 상태를 처음으로 돌린다
- **4. 「@태경님」 알림 (`MentionNotice`·`MentionNotifier`)**: 방 글에 `@태경님`(또는 방에서 정해진 내 이름)이 있으면 알림 창에 띄운다 — 내 글·안내 글 제외, 처음 보는 방은 경계만 학습, 방별 글 번호(`Prefs.mentionSeen`)로 같은 글은 한 번만. 알림을 누르면 `MainActivity.EXTRA_ROOM`으로 그 방이 바로 열린다. 워크스페이스 카드 새로고침과 루미의 1분 방 확인(`OverlayController.watchRoom`) 두 길에서 같은 알림기를 쓴다
- **5. 웹 음성 다리 (`HomehubVoice`)**: 홈허브 WebView에 `@JavascriptInterface` `window.LinkongVoice`를 심었다 — `speak`·`stop`(폰 TTS)·`listen`(한 번 듣기)·`micStart`·`micStop`(마이크 양보)·`available`·`version`. `onPageFinished`에서 `window.LinkongVoiceInfo`를 남기고 `linkongvoice` 이벤트를 쏜다. 같은 사이트 페이지만([HomehubVoice.trusted]), 글은 300자까지([HomehubVoice.speech]). `HomeHubRelay`·`DeskUi`는 손대지 않았다
- **버전**: `versionName 4.5.0` / `versionCode 32`. 단위 테스트 **367개**(v4.4.10의 327개 + 40개: `WakeWordTest`·`ChatKeyboardTest` 보강, `MicYieldTest`·`MentionNoticeTest`·`HomehubVoiceTest` 신규), `lintDebug` 0 errors, `assembleRelease` 통과

## v4.4.10 변경 (versionCode 31) — 키보드가 올라와도 최근 대화가 따라온다 · 대화방 머리 한 줄
대표님 보고(12-10): **"워크스페이스 대화창에 키보드가 올라가면 대화도 그에 맞춰 올라가야 되는데 키보드만 올라가고 최근 대화는 채팅창에 가려져"** · **"키보드가 있으면 보이는 양이 너무 작은데 방목록이랑 제목있는 쪽 칸을 줄이고 한줄에 적혀있어도 되겠다"**. 두 가지를 함께 고친 빌드입니다.

- **원인 1 — 창이 줄지 않았다(`adjustPan`)**: `AndroidManifest.xml`의 `MainActivity`에 `windowSoftInputMode`가 없어 시스템이 `adjustUnspecified`로 정했고, 위는 머리·아래는 입력창·가운데만 스크롤인 이 화면에서는 `adjustPan`으로 풀렸다. 창이 줄지 않으니 입력창과 최근 글이 **그대로 키보드 밑에** 남았다. 이제 `android:windowSoftInputMode="adjustResize"`를 적어 창이 키보드 높이만큼 줄어든다
- **원인 2 — 줄어도 따라오지 않았다**: `adjustResize`로 창이 줄면 `ScrollView`는 높이만 작아지고 `scrollY`는 그대로라, 보던 최근 글이 입력창 밑으로 밀려난다. `detailScroll`의 높이 변화를 `addOnLayoutChangeListener`로 받아(`MainActivity.onDetailResized`) **맨 아래를 보고 있었으면(또는 입력창에 커서가 있으면) 맨 아래로 다시 붙인다**(`pinDetailToBottom`, `scrollTo`로 끝까지 — 커서를 빼앗지 않는다). 위로 올려 지난 글을 읽는 중이면 읽던 자리를 지킨다
- **머리 한 줄 (`activity_main.xml`)**: 제목 줄은 높이 26dp·`← 목록`·이름 14sp로 낮추고, 참가자 칩과 담당 업무를 **한 줄**(`detailSubRow`)로 붙였다(담당 업무 2줄 → 1줄, 말줄임). 대화 목록 위·아래 여백과 입력창 패딩도 조금 줄였다
- **키보드가 올라오면 둘째 줄을 접는다**: 높이가 96dp 넘게 줄면 키보드로 보고(`ChatKeyboard.IME_MIN_DP`) `detailSubRow`를 `GONE` — 머리 46→26dp 구간이 사라져 **대화가 보이는 자리가 60~70dp 늘어난다**. 키보드가 내려가면 다시 편다. 문턱 아래 변화(접었다 펴며 생기는 20dp)는 키보드로 읽지 않아 깜빡이지 않는다
- **목록 카드**: 카드 입력창을 누르면 그 입력칸이 보이는 자리까지 스크롤해(`requestRectangleOnScreen`) 키보드 밑에 깔리지 않게 했다
- **순수 셈으로 분리**: `ChatKeyboard.kt`(`atBottom`·`keyboardUp`·`follow`)가 화면 없이 판단하고 `ChatKeyboardTest`가 지킨다 — 맨 아래 판정(손가락 오차 24dp·내용이 짧을 때·높이를 모를 때), 키보드 판정(줄면 올라옴·늘면 내려감·작은 변화는 그대로), 따라가기(맨 아래 / 읽는 중 / 입력창에 커서)
- **단위 테스트**: `ChatKeyboardTest` 14개 신규 — 기존과 함께 **327개 전부 통과**(`gradle test`, debug·release 각각), `gradle lintDebug` 오류 0
- 버전 `4.4.10`(31), User-Agent `Linkong/4.4.10`

## v4.4.9 변경 (versionCode 30) — 뮤즈 한도 게이지
사이드바 피클 한도 상태바가 **피클 셋만** 보이던 것을, **한도를 실어 오는 뮤즈 참가자(`쿵`·`콩`)** 까지 함께 보이게 한 빌드입니다.

- **거르던 자리**: `PickleBars.fromPeers`가 `machine == "pickle"`인 세션만 남겨서, `machine`이 `muse`인 뮤즈가 한도를 줘도 목록에서 빠졌다. 이제 **피클은 늘**(한도가 없으면 `—`), 피클이 아닌 세션은 `quotaPct != null || quotaExhausted`인 것만 넣는다 — 한도가 없는 크루·오르카·웹 손님은 예전처럼 빠진다
- **차례와 색**: `금콩 → 태콩 → 귤콩 → 그 외(이름순)`. 금콩 초록·태콩 하늘·귤콩 분홍은 그대로, 뮤즈·새 피클은 이름 해시로 `CYCLE` 팔레트(보라·노랑·청록·빨강·파랑·연보라·주황·민트)에서 제 색을 받는다 — 같은 이름은 늘 같은 색
- **한도 읽기**: `RoomJson.parsePeers`는 이미 `machine`을 가리지 않고 `quota`/`quotaRemainingPct`를 읽고 있었다(피클일 때만 `pickleId`를 채운다) — 이번에 그 사실을 주석과 테스트로 고정했다
- **단위 테스트**: `PickleQuotaTest` +6(뮤즈 섞인 목록의 파싱·정렬·색·`null` 비피클 제외·`exhausted`만 온 뮤즈·저장/복원)

## v4.4.7 변경 (versionCode 28) — 피클 한도 상태바 · 참가자 팝업
링콩 워크스페이스에서 **피클이 얼마나 남았는지**와 **방에 누가 어떤 상태로 있는지**를 볼 수 있게 한 빌드입니다. aigit `main`(`e6b986e`, 12-10)이 내려주는 `quota`/`quotaRemainingPct`를 씁니다.

- **왼쪽 사이드바 피클 한도 상태바**: `업무방` 목록 아래·`+ 새 업무방` 위에 피클마다 이름·`OO%`·**100%에서 닳는 바**를 그린다. 색은 금콩 초록 `#22C55E`·태콩 하늘 `#38BDF8`·귤콩 분홍 `#F472B6`, 새로 연결한 피클은 이름 해시로 고유 색을 순환 배정해 **연결만 하면 자동으로 목록에 붙는다**. 값은 `GET /api/peers?v=2`의 피클 세션(`machine == "pickle"`)에서 읽고, 60초에 한 번 다시 본다(`↻`). `exhausted`면 `한도 소진`+0%, 아직 값을 못 받은 피클은 `—`+회색 트랙만 — **0%/100%를 지어내지 않는다**. 좁은 화면·사이드바를 접었을 때는 같은 값이 상단 가로 칩 줄로 보인다
- **참가자·연결상태 팝업**: 방 머리의 `pickle dots +2` 칩(카드·대화방 모두)을 누를 수 있게 하고, `GET /api/rooms/{id}`의 `people[]`·`typing[]`로 **전체 참가자**를 연다 — 아이콘·이름·종류(`pickle`/`닷`/`웹`/`플러그인`)·상태(`돌고 있음`/`연결됨`/`초대 대기`/`응답 없음`/`나감`)와 피클이면 `남음 OO%`(또는 `한도 소진`) 배지. 읽은 목록은 방별로 폰에 저장해 팝업이 바로 열리고, `↻ 새로고침`으로 다시 읽는다
- **해석은 순수 함수로**: `PickleQuota.kt`(`QuotaJson`·`PickleBars`·`RoomPeopleJson`)가 `null`·`exhausted`·`0..100` clamp·`allowance` 나눗셈·참가자 상태 문구를 맡고, `OfficeClient.roomPeople`이 방 참가자를 읽는다(방 조회가 글 전체를 함께 주므로 이 요청만 4MB까지)
- **단위 테스트**: `PickleQuotaTest` +22(quota 해석·clamp·allowance 0·exhausted·숫자 문자·색·문구·바 비율·저장/복원·참가자 상태·typing), `RoomJsonTest` +2(피클 세션 한도·피클 아닌 세션에 필드 없음) — 기존 테스트와 함께 **302개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.7`(28), User-Agent `Linkong/4.4.7`

## v4.4.6 변경 (versionCode 27) — 홈허브 사진·일정 파일 고르기 · ThinQ 지시문 이름
홈허브 탭을 코드로 훑어 **폰에서만 조용히 막혀 있던** 두 가지를 고친 빌드입니다. 화면에 있던 버튼이 실제로 동작하게 됩니다.

- **웹의 파일 고르기 (`WebChromeClient.onShowFileChooser`, `HomehubFiles`)**: v4.4.5까지 이 자리가 없어서, 홈허브의 **사진 액자 「사진 올리기」**(`<input type="file" accept="image/jpeg,image/png,image/webp" multiple>`)와 **타임트리 일정 가져오기**(`.ics`)는 버튼을 눌러도 안드로이드 WebView가 아무 일도 하지 않았다(아이패드·사파리에서는 되던 일). 이제 `ACTION_OPEN_DOCUMENT`(없으면 `ACTION_GET_CONTENT`)로 시스템 파일 창을 띄우고, 고른 파일을 `content://` 주소로 웹에 돌려준다. 사진은 여러 장(`multiple`)을 받고, **홈허브(와 하위 도메인) 페이지일 때만** 창을 연다 — 이 WebView는 로그인 세션을 들고 있다. 취소·실패는 반드시 `null`로 답해 웹의 파일 칸이 멈추지 않게 하고, 웹 화면을 끌 때(`toggleOfficeWeb`)·화면이 닫힐 때(`onDestroy`) 잡아 둔 요청도 닫는다
- **`accept` → MIME (`HomehubFiles.mimeTypes`)**: `".ics"`는 MIME이 아니라 확장자다. 그대로 `type=`에 넣으면 DocumentsUI가 **아무 파일도 보여 주지 않으므로** `text/calendar`로 옮기고, `*.ics`·`ics`·`.png` 같은 표기도 받는다. 확장자 여러 개는 `EXTRA_MIME_TYPES`로 넘기고 `type`은 전체로 둔다
- **콘텐츠 접근**: 고른 사진은 `content://`로 건네지므로 WebView의 `allowContentAccess`를 켰다(로컬 파일 `allowFileAccess`는 계속 끔). 이 앱은 저장소 권한(`READ_MEDIA_*`)이 없어 방금 고른 파일(임시 허용) 말고는 읽히지 않는다
- **ThinQ 지시문 이름 (`HomeHubRelay.PACKAGE_NAMES`)**: 홈허브 `lib/thinq-app.mjs`는 TV·조명·난방·환기·가스밸브를 **기기 id**(`tv`·`light.living`·`heat.bedroom1`·`vent`·`gas`)로 보내고 `packageName`(`com.lgeha.nuts`)을 함께 싣는다. 이름표가 없어 지시문이 `"com.lgeha.nuts 앱에서 …"`로 시작하던 것을 `"LG ThinQ 앱에서 …"`로 고쳤다(AI가 읽는 문장. 패키지는 여는 데 그대로 쓴다)
- **점검해서 문제 없던 것(같은 PR에서 확인)**: 홈허브 `route`·`target` 대조(`thinq`·`lg_thinq`·`thinq_relay` + 기기 id 전부 릴레이가 처리, 안전 가드가 정상 명령을 막지 않음), Basic 로그인 저장·자동 재시도·초기화, 마이크 허용, 워크스페이스 방별 초안·전송 잠금·429 간격·대화방 스크롤
- **단위 테스트**: `HomehubFilesTest` 12개(사진 accept 3종·`.ics`→`text/calendar`·별표 확장자·모든 파일·와일드카드 MIME·깨진 MIME 버리기·중복 제거·여러 장 모드·안드로이드 상수 일치·홈허브/외부 페이지 판별), `HomeHubRelayTest` +2(기기 id 대상도 `LG ThinQ` 이름, 이름 모르는 패키지는 패키지 그대로) — 기존 테스트와 함께 **278개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.6`(27), User-Agent `Linkong/4.4.6`

## v4.4.5 변경 (versionCode 26) — 릴레이 자기 앱 차단 해제 · 대상 앱 바로 열기
홈허브 탭에서 버튼을 눌러 릴레이 명령을 실행하면 "지금 링콩 앱 화면에 있어서…"로 막히고 명령이 수행되지 않던 긴급 수정입니다. 더해서, 실패·중단인데도 홈허브에 `ok:true`로 보고되던 문제를 고쳤습니다.

- **자기 앱 창 차단 해제**: 명령을 실행하는 순간 앞 화면이 링콩 자신(홈허브 탭)이면 `ToolExecutor`가 모든 도구를 막았다. 이제 자기 창에서도 **나가는 일**(`open_app`·`go_home`·`wait_seconds`)과 읽기는 열리고, **자기 창을 누르거나 고치는 일**(`click_node`·`click_by_text`·`tap_xy`·`scroll`·`swipe`·`drag`·`edit_text`)은 릴레이여도 막는다 — 채팅 패널의 `보내기`는 여전히 주인 손가락만 누른다(`ToolExecutor.ownWindowBlock`)
- **대상 앱 바로 열기 (`open_app`)**: 릴레이 명령에 `params.packageName`(예: `com.lgeha.nuts`)이 오거나 대상이 `thinq`·`lg_thinq`·`thinq_relay`(LG ThinQ)면 `packageManager.getLaunchIntentForPackage` + `FLAG_ACTIVITY_NEW_TASK`로 **앱을 직접 실행**하고, 화면이 넘어오지 않으면 `GLOBAL_ACTION_HOME`으로 홈을 거쳐 한 번 더 띄운다. 홈 화면에 아이콘이 없어도 열린다. 미설치·실행 화면 없음은 60단계를 쓰지 않고 바로 친절한 실패 메시지
- **`open_app` / `launch_app` 명령**: 앱을 여는 것만 시키는 명령도 지원(대상 이름·패키지로 지시문 생성). 패키지 형식 검증(`^[A-Za-z][\w]*(\.[A-Za-z][\w]*)+$`), 금융 앱 차단, 설치 여부 확인
- **실패는 실패로 보고**: 모델이 말로 마무리하면 무조건 `ok:true`로 가던 것을, 마지막 동작이 실패했거나 중단됐으면 `ok:false` + 사유로 고쳤다(`HomeHubRelay.commandOk`). 명령이 시작조차 못하면(접근성·키·일시정지) 2분을 기다리지 않고 즉시 실패로 돌려준다
- **단위 테스트**: `HomeHubRelayTest` +11(LG ThinQ 이름 3종·패키지 매핑·`packageName` 우선·형식 검증·`open_app` 지시문·`ok` 보고 규칙), `ToolExecutorTest` 4(자기 창 경계) — 기존 테스트와 함께 **264개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.5`(26), User-Agent `Linkong/4.4.5`

## v4.4.4 변경 (versionCode 25) — 홈허브 마이크 허용 · Basic 로그인
홈허브 탭 스크린샷에서 두 가지가 막혀 있어 긴급으로 고친 빌드입니다. (1) 웹 화면의 🎤를 누르면 `"마이크 권한이 필요해요"`로 막히고, (2) 홈허브의 Caddy `basic_auth`가 돌려주는 `401`을 받는 코드가 없어 **데모 모드**로 떨어졌습니다.

- **마이크 (`WebChromeClient.onPermissionRequest`)**: 신뢰된 홈허브 origin(`https` + 같은 host/하위 도메인)이 **오디오 캡처만** 요청하면, 앱에 `RECORD_AUDIO`가 이미 허용돼 있을 때 즉시 `grant`. 아직이면 요청을 잡아 두고 런타임 권한을 한 번 물어 결과에 따라 `grant`/`deny`하고, 페이지가 떠나면(`onPermissionRequestCanceled`) 잡아 둔 요청을 버린다. 카메라·화면 공유는 함께 와도 내주지 않는다
- **Basic 로그인 (`WebViewClient.onReceivedHttpAuthRequest`)**: 첫 시도에 저장된 아이디·비밀번호가 있으면 묻지 않고 `proceed`. 없거나 이미 한 번 실패해 다시 물은 경우(`useHttpAuthUsernamePassword() == false`)에는 아이디(기본 힌트 `taekyeong`)·비밀번호 창을 띄워 확인 시 `host+realm` 기준으로 이 폰에만 저장하고 `proceed`, 취소 시 `cancel`. 같은 요청이 반복되면 창을 2번까지만 띄우고 그 뒤엔 `cancel` — 401 무한 루프를 막는다. 홈허브가 아닌 host에는 아무 값도 넣지 않는다
- **설정**: 「홈허브 로그인 초기화」 버튼 — 저장된 자격증명을 모두 지우고 안내 토스트
- **단위 테스트**: `HomehubAuthTest` 25개(마이크 origin 허용·거절, 하위 도메인, `http`/`javascript` 차단, 요청 host 판별, 오디오만 골라내기, `host+realm` 열쇠·저장 이름, 자동 로그인 조건, 무한 루프 방지 창 횟수) — 기존 테스트와 함께 **249개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.4`(25), User-Agent `Linkong/4.4.4`

## v4.4.3 변경 (versionCode 24) — 채팅창 프로필 아바타 복구 · `Pickle Desk` 스타일 워크스페이스
`Pickle Desk` 참고 화면에 비해 워크스페이스가 투박하고, **채팅창에서 누가 쓴 글인지 알 수 없다**는 피드백을 반영한 빌드입니다. 방 카드의 대화를 한 줄 텍스트 뭉개기에서 **아바타가 있는 말풍선**으로 바꾸고, 워크스페이스 전체를 사이드바·도구 모음이 있는 작업판으로 다시 지었습니다.

- **화자 아바타·색 (`DeskSpeakers`, `DeskUi`)**: 글마다 `[원형 아바타] [이름(고유색) · 시각] / [말풍선]` 행으로 그린다. `avatar_url`이 있으면 **원형 사진**을 비동기로 올리고(https만, 메모리 캐시, 리다이렉트로 http 내려가는 것도 차단), 없거나 오기 전에는 참여자 고유 색 원형 배지에 이모지/초성이 남는다. 대표님 지정 색: **금콩 초록 `#16A34A`**, **태콩 하늘 `#0EA5E9`**, **귤콩 분홍 `#EC4899`** — 셋 다 피클 🥒 배지이고 색으로 갈린다. **병석(닷)은 원래 닷 아바타(`avatar_url`) 우선**, 없을 때만 🤖 · `#2563EB`. 내 글은 🧑‍💻 · `나` · 하늘색 말풍선으로 AI 글과 구분된다
- **아바타 주소 해결 (`DeskAvatar`)**: 서버의 상대 경로(`/api/media/…`)를 방 주소와 결합해 절대 주소로 만들되 **https만** 통과. `http:`·`javascript:`·`data:`·`file:`은 `null`(열지 않음)
- **`Pickle Desk` 레이아웃 (`activity_main.xml`)**: 옅은 회색(`#F4F6FA`) 바탕 위 **둥근 흰 카드(14dp, `#E2E8F0` 테두리)**. **왼쪽 사이드바**는 넓은 화면(≥600dp)에서 업무방 목록(상태 점·이름·대화 수)과 `+ 새 업무방`, 하단 **계정 연결·오늘 사용량** 요약을 보여 주고 `☰`/`‹` 토글로 접고 펼 수 있다. 좁은 화면(<600dp)에서는 같은 목록이 상단 가로 칩 바로 나온다
- **상단 도구 모음**: 상태 필터 **`전체`/`진행 중`/`대기`**(읽지 않은 글 또는 10분 안에 글이 오간 방 = 진행 중), 글자 크기 **`가 -` · `15` · `가 +`**(14~20, 저장값은 12~22로 자름, 기본 15, 본문에 즉시 반영), 열 수 **`자동`/`1열`/`2열`/`3열`**(손으로 고르면 너비 규칙을 이김, `Prefs`에 저장), **`전체 새로고침`**. 오른쪽 위에는 링콩이 실제로 센 **Gemini 오늘 사용량** 그대로
- **방 카드**: 방 아바타 + 이름 + **연결 상태 배지**(연결됨/확인 중/연결 오류) + 개별 `↻` + `↗`, 담당 업무 한 줄(탭해서 편집), **스크롤되는 대화창**(`NestedScrollView`, 최근 15줄), 하단 `○○에게 업무를 요청하세요` 입력창 + `보내기 ↑`. `↗`·머리·대화창을 누르면 v4.4.2 전체화면 방(최근 50줄·`← 방 목록`·`RoomDrafts` 공유)이 그대로 열린다
- **사용량·한도는 방마다 달지 않는다**: 방 카드에는 지어낸 `%`도, 방별 한도도 넣지 않는다. **워크스페이스 홈**(왼쪽 사이드바 계정 카드 + 상단 바)에서 `Gemini 오늘 N토큰`, `예상 N원 · 무료 티어면 0원`, `한도 조회 미지원 · 한도 소진 보고 N곳`을 한눈에 본다 — 이 폰이 실제로 아는 값만 적는다
- **단위 테스트**: `WorkspaceDeskTest` 36개(금콩/태콩/귤콩/병석 색·아바타, 이름 해시, `avatar_url` 상대·절대·`http`/`javascript`/`data` 차단, 글자 크기 clamp·단계, 열 수 자동·수동, 상태 필터·11분 경계, 연결 배지, 홈 사용량·한도 문구, 서버 시각 파싱, 사이드바 폭) — 기존 테스트와 함께 **224개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.3`(24), User-Agent `Linkong/4.4.3`

## v4.4.2 변경 (versionCode 23) — 방 들어가기 전체화면 · 방 하나면 1열 꽉 채우기
카드에 세 줄만 잘려 보이던 방을 **진짜 그 방 안으로 들어가** 읽고 답하는 빌드입니다. 폴드7을 펼쳤을 때 방이 하나면 왼쪽 반만 차고 오른쪽이 비던 문제도 고쳤습니다.

- **방이 하나면 1열 (`WorkspaceLayout.columnsFor(widthDp, roomCount)`)**: 방 개수가 1이면 화면 폭과 상관없이 1열을 돌려준다 — 폴드7 펼침(674dp)에서도 카드가 가로를 꽉 쓴다. 방이 둘 이상이면 기존 규칙(`<600dp` 1열, `600~999dp` 2열, `≥1000dp` 3열) 그대로다
- **워크스페이스의 두 상태 (`MainActivity.activeRoomId`)**: `null`이면 방 목록, 값이 있으면 대화방. 목록(`workspaceList`)을 숨기고 대화방(`roomDetail`)이 같은 자리를 채운다. 방 카드의 **제목·최근 대화·「들어가기 ›」** 어디를 눌러도 그 방으로 들어간다
- **대화방 화면**: 상단 바에 `← 방 목록`·방 이름·참여자 배지·담당 업무 한 줄(눌러 편집)·`↻`. 가운데는 **최근 30~50줄**(`RoomDetail.MAX_LINES = 50`)을 스크롤해 읽고, 입장·새 글·보낸 직후에는 맨 아래로 내려간다(주인이 위로 올려 지난 글을 읽는 중이면 자리를 뺏지 않는다). 하단은 그 방의 입력창과 「보내기」
- **글이 읽히게 (`RoomDetail`)**: 글마다 `이름 · 02:46` 머리를 붙이고(내 글은 `나`), 서버 시각은 시분만 남기며, 코드펜스·`**`·`#`·`>`·목록 기호 같은 마크다운 표시를 지우되 **줄바꿈은 그대로** 둔다. 한 글 본문은 1,500자까지
- **초안·전송 중 공유**: 대화방 입력창과 목록 카드 입력창이 같은 방별 초안(`RoomDrafts`)·전송 잠금(`sending`)을 쓴다 — 카드에서 쓰다 들어와도 글이 그대로이고, 어디서 보내든 그 방만 잠긴다. 캐시도 80줄로 늘려(`OfficeClient.ROOM_CACHE_LINES`) 50줄을 그려도 새 글이 밀려나지 않는다
- **뒤로가기 (`OnBackPressedCallback`)**: 대화방에서 Android 뒤로가기를 누르면 앱이 닫히지 않고 방 목록으로 돌아온다(목록에서는 원래대로 앱 종료)
- **단위 테스트**: `RoomDetailTest` 18개(시각 정리·머리·줄바꿈 유지·마크다운 정리·코드펜스·빈 줄·긴 글 자르기·50줄 상한·그리기), `WorkspaceTest`에 방 하나면 1열·둘 이상 너비 규칙·목록↔대화방 초안 공유 3개 추가 — 기존 테스트와 함께 **188개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.2`(23), User-Agent `Linkong/4.4.2`

## v4.4.1 변경 (versionCode 22) — 비서실 주소 동기화 · 워크스페이스 오류 버튼
v4.4.0에서 오라클 주소(`https://168-110-12-217.sslip.io`)를 넣어도 방 요청이 예전 워커(`taekyeong-office.xorud8584000.workers.dev`)로 나가 `403`이 떨어지던 증상을 고친 긴급 빌드입니다.

- **원인**: `OfficeClient.baseUrl()`은 `Prefs.officeBase()`(`office_base`)를 읽는데, 설정 저장(`MainActivity.saveOfficeInputs`)이 링크(`office_link`)만 저장하고 주소는 저장하지 않았다. 그래서 주소가 늘 기본 워커에 머물렀다
- **주소는 링크에서 나온다 (`OfficeAddress`, `MainActivity.saveOfficeInputs`)**: 저장할 때 링크에서 **스킴+호스트(+포트)** 만 떼어 `office_base`에 함께 넣는다. 경로·쿼리·`#k=` 열쇠·사용자 정보는 버리고, 기본 포트(80/443)는 적지 않는다. 빈 칸·`host/r/x`처럼 스킴이 없는 값·`ftp://`는 주소를 건드리지 않는다(기존 주소 유지)
- **기존 폰 자동 마이그레이션 (`OfficeAddress.effectiveBase`, `Prefs`)**: `office_base`가 기본 워커 그대로인데 `office_link`에 읽을 수 있는 주소가 저장되어 있으면 **링크 쪽 주소를 먼저** 돌려준다. 그래서 v4.4.0에서 링크만 넣어 둔 폰도 앱을 다시 켜기만 하면 오라클로 간다(다시 저장할 필요 없음). `Prefs.migrateOfficeBase`가 그 값을 저장값에도 한 번 맞춰 둔다. 손으로 다르게 잡아 둔 주소(기본과 다름)는 그대로 지킨다
- **워크스페이스 오류 CTA (`btnWorkspaceFix`)**: 방 목록을 못 볼 때(방 주인 열쇠 없음·`403`·주소 오류·응답 없음) 오류 문구 아래에 **「설정에서 주소·열쇠 넣기」** 버튼이 나온다. 누르면 설정 탭으로 바꾸고 **`3. 태경비서실`** 제목까지 스크롤한다(설정 화면은 그동안 숨어 있어 측정 전이므로 첫 레이아웃이 끝난 뒤 위치를 읽는다). 방 목록이 정상으로 오면 버튼은 사라진다
- **단위 테스트**: `OfficeAddressTest` 15개 — origin 추출(경로·쿼리·열쇠 제거, 대소문자, 포트·기본 포트, 사용자 정보, 빈 값·스킴 없음·`ftp`·공백), 링크 우선 폴백(기본 주소·기본+슬래시·빈 주소), 링크 없음·읽을 수 없는 링크·손으로 잡은 주소 보존. 기존 테스트와 함께 **166개 전부 통과**(`gradle test`, `lintDebug` 오류 0)
- 버전 `4.4.1`(22), User-Agent `Linkong/4.4.1`

## v4.4.0 변경 (versionCode 21) — 멀티 AI 워크스페이스 · 홈허브 탭
앱을 **하단 탭 셋(홈허브 · 워크스페이스 · 설정)** 으로 나눈 빌드입니다. 홈허브는 집 안을 바로 제어하는 웹 화면, 워크스페이스는 여러 AI 방을 한 화면에서 동시에 보며 방마다 따로 입력하는 작업판입니다.

- **하단 탭 (`MainActivity`, `activity_main.xml`)**: 기존 설정 패널은 화면 전체를 덮는 오버레이에서 **탭 하나**가 되었고(그래서 설정을 열어 둔 채로도 홈허브·워크스페이스로 돌아갈 수 있다), 헤더의 ⚙️·×·뒤로 가기가 같은 탭 이동을 쓴다. 기존 설정 항목(접근성·Gemini 키·모델·비서실 주소/열쇠·홈허브·루미·호출어·사용량·금융 가드·마지막 크래시)은 그대로다
- **홈허브 탭 WebView (`HomehubWeb`, `MainActivity.configureWeb`)**: 기본 주소 `https://home.168-110-12-217.sslip.io`(설정 4번에서 변경). https만 열고 `javascript:`·`file:`·`data:`·`content:`·`intent:`는 WebView에서도, 바깥 앱으로도 넘기지 않는다. 같은 호스트(와 그 하위 도메인)만 WebView 안에 머물러 로그인 쿠키가 다른 사이트로 가지 않고, 다른 https 사이트는 외부 브라우저로 보낸다. 로컬 파일·콘텐츠 접근을 끄고(`allowFileAccess=false`, `allowContentAccess=false`) 새 창도 막았다. WebView를 만들지 못하거나 연속 두 번 죽은 경우는 지금처럼 안전 모드로 연다
- **반응형 다열 (`WorkspaceLayout`)**: 화면 너비(dp)로 열 수를 정한다 — 600dp 미만 1열, 600~999dp 2열, 1000dp 이상 3열. 카드는 방마다 한 번만 만들고 **열 컨테이너에 옮겨 담기만** 하므로, 폴드 접힘/펼침·회전에서 입력창의 글과 포커스가 그대로 남는다(`configChanges`로 액티비티 재생성을 피하고 `onConfigurationChanged`에서 열만 다시 나눈다)
- **방 카드 (`item_room_card.xml`, `MainActivity`)**: `GET /api/rooms`의 방 이름·참여자 로고(`hs`)·인원수 배지, `Prefs`에 `roomId`별로 저장하는 **담당 업무 한 줄**(눌러서 편집), `GET /api/rooms/<id>/messages`의 **최근 3줄**, 방별 입력창과 「보내기」. 전송 중 상태는 방별로만 잠그고, 다른 방은 그대로 쓸 수 있다
- **방별 초안 격리 (`RoomDrafts`, `Prefs.roomDrafts`)**: 초안을 `roomId` 하나에 글 하나로 두고(빈 글은 항목 삭제), 화면을 새로 그리거나 탭을 옮기거나 앱이 다시 켜져도 방별로 되살린다. 회전·재실행에서도 섞이지 않는다
- **`OfficeClient` 방별 분리**: 기존 단일 방(`officeRoom`·`fetch`·`chat`·`send`)은 그대로 두고 `chatRoom(ctx, roomId, …)`·`sendRoom(ctx, roomId, text)`를 더했다. 방별 커서(`Prefs.roomCursor`)·방별 캐시(최근 40줄)·방별 요청 간격과 429 쿨다운(`RoomGate`)을 써서, 여러 방을 동시에 조회·전송해도 서로의 자리를 덮어쓰지 않고 한 방의 4초 간격이나 45초 쿨다운이 다른 방을 막지 않는다. 방금 보낸 방은 간격을 건너뛰고 바로 다시 읽어 보낸 글이 카드에 보인다
- **새 방 (`GET /api/peers?v=2` → `POST /api/rooms` `{kind:"chat", who:[{machine,key}]}`)**: 「+ 새 방」이 초대할 세션을 1~10명 고르게 하고, 규격 그대로 방을 연다. 방 주인 열쇠가 없거나 초대할 세션이 없으면 **무엇을 먼저 하면 되는지** 한 줄로 알리고 아무것도 만들지 않는다
- **사용량 표기 (`WorkspaceText.usageLine`)**: 워크스페이스 오른쪽 위에 링콩이 실제로 센 **Gemini 오늘 토큰·예상 금액**만 표시한다. 피클·부이·닷 같은 바깥 계정의 사용률은 이 폰이 알 수 없으므로 표시하지 않는다
- **단위 테스트**: `WorkspaceTest` 26개(열 수·열 나누기, 방별 초안 격리·저장/복원·키 다듬기, 방별 4초 간격·429·Retry-After·방 잊기, 사용량·미리보기·배지·담당 업무 문구), `HomehubWebTest` 13개(주소 다듬기, https/호스트 판별, 하위 도메인·다른 사이트, 위험한 스킴), `RoomJsonTest`에 방 목록 `hs`·초대 목록 파싱 4개 — 기존 테스트와 함께 **151개 전부 통과**(`gradle test`, `lintDebug`)
- 버전 `4.4.0`(21), User-Agent `Linkong/4.4.0`

## v4.3.0 변경 (versionCode 20) — 홈허브 릴레이 수신
홈허브에 명령을 넣으면 **공기계 링콩이 대신 실행**하는 빌드입니다. 공식 API가 없는 앱(홈브레인·이마주·노크타운, 나중에 차량)을 홈허브가 큐에 넣고, 이 폰이 접근성으로 그 일을 해 냅니다. 안전 가드와 중복 방지가 함께 들어갔습니다.

- **설정 4번 「홈허브 릴레이」 (`MainActivity`, `activity_main.xml`, `Prefs`)**: 홈허브 주소·릴레이 키(`HOMEHUB_RELAY_KEY`)·켜기/끄기 스위치·최근 상태 한 줄. 주소는 `https://homehub.example` 또는 집 안 `192.168.0.7:8787`(스킴을 안 적으면 집 주소는 http, 바깥 주소는 https로 다듬는다). **릴레이 키는 방 열쇠와 같이 폰에만 저장**되고 화면에는 "저장됨"만 보인다. 「연결 확인」은 `?peek=1`로 명령을 가져가지 않고 주소·키·대기 건수만 확인한다
- **릴레이 클라이언트 (`HomeHubRelayClient`)**: 접근성 서비스가 붙으면 폴링 스레드가 `GET {주소}/api/relay/pending`(`X-Homehub-Key`)을 **4초 간격**으로 부른다. 스위치가 꺼졌거나 주소·키가 없거나 ⏸ 일시정지 중이거나 이미 주인의 명령을 수행 중이면 **`GET` 자체를 보내지 않는다** — 홈허브는 한 번 건네준 명령을 2분간 다시 보여 주므로, 실행할 수 없을 때 가져가면 그 명령이 헛되이 전달된 것으로 표시된다
- **실행은 기존 흐름에 위임**: `HomeHubRelay.instruction`이 명령을 링콩의 말로 옮기고(예: `{"target":"homebrain","action":"call","params":{"text":"거실 에어컨 켜줘"}}` → "홈브레인 앱을 열어서 「거실 에어컨 켜줘」라고 전해 줘. 앱이 없으면 지금 화면에서 찾아서 해 줘."), `AgentEngine`이 화면 읽기→누르기로 수행한다. 새 실행 엔진을 만들지 않아 금융 가드·일시정지·금융 앱 차단이 그대로 적용된다
- **결과 보고**: `POST {주소}/api/relay/result` (`Content-Type: application/json`, `X-Homehub-Key`)로 `{id, ok, message, state}`. 성공하면 `state`도 보낸다(차량: `engine`·`locked`·`climate`·`temp`, 에이전트: `online`·`last`). 접근성 꺼짐·API 키 없음·일시정지·120초 초과는 `ok:false`와 이유를 돌려준다(조용히 성공으로 보고하지 않는다)
- **안전 가드 — 차량·도어락 기본 제외 (`HomeHubRelay.refusal`)**: `vehicle.primary`·`bluelink`·`car`·`doorlock`·`도어락`·`현관문` 대상, `engine_start`·`lock`·`unlock`·`climate_*`·`open_door` 동작은 **실행하지 않고** `ok:false` + `"차량·도어락 제어는 안전 설정에서 제외됨"`을 돌려준다. 큐에 들어온 한 줄이 곰 폰의 손이 되므로, 문이 열리거나 시동이 걸리는 일은 화면으로 되돌릴 수 없고 주인이 그 자리에 없을 수 있다. 4.3.0에는 이 가드를 푸는 설정 화면이 없다(`refusal(command, allowSensitive = true)`가 나중에 붙일 자리). 첫 테스트 대상은 거실 조명 같은 단순한 집 안 조작이다
- **중복 실행 방지 (`HomeHubRelay.Recent`)**: 실행한 명령 id와 결과를 최근 50건 기억한다. 결과 POST가 늦거나 실패해 홈허브가 같은 명령을 다시 보내면 **다시 실행하지 않고 기억한 결과만 재보고**한다(불이 두 번 켜지거나 신청이 두 번 나가지 않는다). 상태 줄에 `중복 N 건너뜀`으로 보인다
- **주소 보안 (`HomeHubRelay.urlProblem`)**: https는 어디든, http는 localhost·사설 IP(10/8·172.16/12·192.168/16)·`.local`·`.lan` 같은 집 안 주소에만. 공개 주소를 http로 적으면 설정 단계에서 막는다(릴레이 키가 평문으로 지나가지 않게). 이를 위해 매니페스트의 평문 허용을 켜되, 목적지를 코드가 정한다
- **상태 표시 (`HomeHubRelay.statusText`)**: 스위치만 켜 두고 주소·키가 비어 조용히 아무것도 안 하는 상태를 만들지 않는다 — 꺼짐/주소 없음/키 없음/접근성 꺼짐/일시정지/아직 확인 전/마지막 확인 결과를 한 줄로 보여 주고, 덜 된 채로 스위치를 켜려 하면 도로 내리며 무엇을 먼저 넣을지 말한다
- **단위 테스트**: `HomeHubRelayTest` 27개 — 주소 다듬기·사설 주소 판별·공개 http 차단, 계약 그대로의 파싱(빈 큐·params 없음·id 없음·`agent` 필드·배열 응답·실패 응답), 결과 본문·기기 상태 추정, 지시문(차량·에이전트·모르는 대상), 안전 가드(차량·도어락 거절, 조명·에이전트 통과, 명시적 해제), 중복 방지(기억·재수신·오래된 것 버리기), 상태 한 줄. 기존 81개와 함께 **108개 전부 통과**(`gradle test`, `lintDebug`)
- 버전 `4.3.0`(20)

## v4.2.2 변경 (versionCode 19) — 호출어 스위치가 실제 상태를 따름
v4.2.1의 후속입니다. 마이크 권한을 **거절했을 때 `swWake` 스위치가 켜진 채로 남던** 마지막 어긋남을 고쳤습니다. 화면·기능은 그대로입니다.

- **호출어 스위치 동기화 (`MainSwitches.wake`, `MainActivity.syncWakeSwitch`)**: v4.2.1에서 거절 시 `pendingWake`는 지우게 했지만, 스위치 그림은 주인이 누른 그대로 켜져 있어 **설정 화면을 닫았다 다시 열기 전까지** "켜져 있는데 듣지 않는" 상태로 남았습니다. 이제 스위치는 저장값 하나만 따릅니다(`wakeOn || pending`). 거절되면 권한 콜백이 대기 요청을 지우고 곧바로 스위치를 끄며, 서비스가 연속 오류·권한 회수로 스스로 멈출 때도 다음 갱신에서 따라 꺼집니다
- **권한 창이 떠 있는 동안**: 대기 요청(`pending`)이 서 있는 짧은 순간만 켜진 채로 보여, 창이 뜨는 사이 스위치가 혼자 꺼졌다 켜지는 것을 막습니다
- **맞추는 시점**: `micPermission` 콜백(거절 직후) · 2초 틱과 `onResume`이 부르는 `refreshNow()` · 설정을 열 때(`loadPrefs`). 스위치를 프로그램으로 바꾸는 동안에는 `binding`을 세워 저장 리스너가 그 값을 주인의 선택으로 오해하지 않게 합니다
- **단위 테스트**: `MainSwitchesTest` 12개(기존 8개 + 스위치 표시 4개 — 켜 둔 값·꺼 둔 값·권한 창 대기·거절 직후)
- 버전 `4.2.2`(19), User-Agent `Linkong/4.2.2`

## v4.2.1 변경 (versionCode 18) — 권한·펫 산책 스위치 동기화
귤콩 검수에서 나온 **스위치가 주인의 뜻과 다르게 보이던 두 곳**을 고친 빌드입니다. 화면·기능은 그대로이고, 스위치가 "지금 실제로 어떤 상태인가"를 말하게 했습니다.

- **마이크 권한 거절 (`MainActivity` `micPermission`)**: 호출어 스위치를 누르고 마이크 권한 창에서 **거절**하면 `pendingWake`를 그대로 두던 것을 결과와 상관없이 지우도록 바꿨다. 예전에는 며칠 뒤 채팅의 🎤로 마이크를 허용하는 순간 호출어 대기까지 저절로 켜졌다(마이크가 열린 채 도는 줄 모르는 상태). 판단은 순수 함수 `MainSwitches.afterMicPermission`으로 옮겨 테스트한다
- **「펫 산책」 스위치 (`MainSwitches.petWalk`, `MainActivity.syncWalkSwitch`)**: 펫을 꾹 눌러 옮겨 `Prefs.petPinned`가 서면 산책은 그 자리를 건드리지 않는데, 스위치는 `petWalk`만 보여 주어 **켜진 채로 남았다**. 이제 스위치는 `petWalk && !petPinned` — 즉 "지금 실제로 걸어 다니는가"를 보여 주고, 앱으로 돌아올 때(`onResume`)·설정을 열 때(`loadPrefs`)·2초 틱마다(`refreshNow`) 맞춘다. 꺼진 스위치를 **한 번 탭**하면 켜지면서 `petPinned`가 풀려 산책이 돌아온다(껐다 켜는 두 번이 필요 없다). 설정의 안내 문구도 그렇게 바꿨다
- **단위 테스트**: `MainSwitchesTest` 8개(놓아 둔 펫의 스위치, 한 번 탭으로 복귀, 권한 허용·거절·무관한 🎤 결과) — 기존 테스트와 함께 **77개 전부 통과**(`gradle test`, `lintDebug` 포함)
- 버전 `4.2.1`(18), User-Agent `Linkong/4.2.1`

## v4.2.0 변경 (versionCode 17) — 홈 위젯 틀 · 「금콩아」 호출어 · 펫 꾹 눌러 이동
홈 화면에서 링콩을 한눈에 보고 바로 말을 거는 빌드입니다. 위젯은 **틀**이고, 가운데 칸은 나중에 원하는 정보를 꽂을 자리로 비워 두었습니다. 같은 빌드에 **펫을 꾹 눌러 끌어다 놓는 손짓**을 더했습니다.

- **위젯 (`LinkongWidgetProvider`, `widget_linkong.xml`)**: 기본 **4×2**(`minWidth` 250dp·`minHeight` 110dp, Android 12+ `targetCellWidth/Height` 4·2), `resizeMode="horizontal|vertical"`로 위아래로 늘리면 가운데 칸이 늘어난다. 위에는 `링콩` 상태 점·상태 한 마디(`일시정지`/`일하는 중…`/`「금콩아」 대기`/`대기 중`)·갱신 시각, 가운데는 커스텀 슬롯, 아래는 `🎤 음성명령`·`🔄 새로고침`·`앱 열기`
- **위젯 데이터 (`WidgetState` / `WidgetText`)**: 값은 `linkong_widget` SharedPreferences 한 곳에만 있고, `setSlot()`이 유일한 쓰기 문이다(최근 요약을 다른 정보로 바꾸려면 이 함수를 부르는 곳만 바꾸면 된다). `AgentEngine.ui()`가 AI의 한 줄마다 슬롯을 갱신해 위젯을 다시 그린다. `WidgetText`는 여러 줄·이모지 접두를 한 줄로 접고(52자), 갱신 시각을 "방금/N분 전/HH:mm"으로 바꾼다(순수 Kotlin, 테스트 대상)
- **위젯 🎤**: 브로드캐스트 → `WakeWordService.ACTION_ONCE`. 백그라운드 포그라운드 서비스 시작이 막히는 폰(Android 12+)에서는 `MainActivity`를 `EXTRA_LISTEN_ONCE`로 열어 같은 일을 한다 — 위젯 버튼이 반응 없이 끝나지 않는다. 마이크 권한이 없으면 앱을 열어 권한 창을 띄운다
- **「금콩아」 호출어 (`WakeWordService`)**: 설정 스위치(`swWake`)로 켜고 끈다. `FOREGROUND_SERVICE_TYPE_MICROPHONE` 포그라운드 서비스가 음성 인식을 계속 다시 걸고, **부분 결과**에서 호출어가 보이면 바로 진동+삑으로 알린 뒤 그 utterance의 최종 결과에서 명령을 받는다. "금콩아 유튜브 틀어줘"처럼 한숨에 말하면 같은 인식 안에서 명령까지 처리하고, "금콩아"만 말하면 이어서 한 번 더 듣는다(`COMMAND_LISTEN_MS` 12초)
- **호출어 매칭 (`WakeWord`)**: 음절 사이 공백을 무시하고(`금 콩 아`), `금콩아·금콩이·금콩야·금공·김콩` 같은 흔한 발음·오인식을 인정하며, "콩" 하나로는 깨우지 않는다. 긴 단어부터 검사해 "금콩아"의 "아"가 명령에 붙지 않는다(순수 Kotlin, 테스트 13개)
- **명령 연결**: 호출어로 들은 말은 오버레이 채팅에 내 말로 한 줄 남기고 `AgentEngine.submit()`으로 기존 파이프라인(오라클 비서방/에이전트)에 그대로 넘긴다. 접근성 서비스가 꺼져 있으면 알림 한 줄로 알린다
- **펫 꾹 눌러 이동 (`PetDrag` / `PetPlacement`, `OverlayController`)**: 펫을 **톡 누르면 채팅**이 열리고, **꾹 눌러(롱프레스 400ms) 끌면 그 자리로 옮겨진다**. 이동 거리는 `scaledTouchSlop`(약 8dp) 안쪽일 때만 롱프레스로 보고, 이동 모드로 들어가는 순간 `performHapticFeedback(LONG_PRESS)`(막힌 기기에서는 35ms 진동)으로 손에 감을 준다. 옮기는 동안 창 좌표(`WindowManager.LayoutParams`, **`MarginLayoutParams` 캐스팅 없음**)를 `updateViewLayout`으로 즉시 옮기고, `PetPlacement.clamp`로 상태줄·내비게이션 바 안쪽으로 가둔다(화면을 돌려도 펫 전체가 보인다). 손을 떼도 채팅은 열리지 않는다. 놓아둔 자리는 `Prefs.petSpotX/Y`에 저장해 다음에 펫을 띄울 때 같은 자리(지금 화면 기준으로 다시 clamp)에 뜨고, `petPinned`가 서는 동안에는 산책(`roam`)·작업 출동(`petWorkAt`)·패널 이동이 그 자리를 밀지 않는다 — 설정의 「펫 산책」을 다시 켜면 풀린다. 판단은 안드로이드 클래스를 쓰지 않는 순수 Kotlin 상태 기계라 `PetDragTest` 19개로 기기 없이 시험한다
- **크래시·자원 방지**: 인식기는 매번 새로 만들고 반드시 `destroy`(플랫폼 인식기 세션 한도), 세대 번호로 늦게 온 콜백을 버리고, 침묵(ERROR_NO_MATCH/SPEECH_TIMEOUT)은 오류로 세지 않고 조용히 다시 걸고, 채팅의 🎤와 마이크가 겹쳐 오는 ERROR_RECOGNIZER_BUSY·ERROR_CLIENT는 0.65초 간격으로 20번까지 참는다(그 사이 채팅 🎤가 끝나면 대기가 스스로 살아난다). 연속 6회 실패·권한 없음은 스스로 멈추고 토글을 꺼진 상태로 맞춘다(유령 서비스 방지). 헤더의 ⏸를 누르면 인식기를 닫아 마이크를 놓고(일시정지 중에는 마이크가 열려 있지 않다), ▶가 눌리면 3초 안에 스스로 다시 건다. 서비스·알림·포그라운드 고지 시작은 전부 `try/catch`
- **권한**: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`(Android 13+, 거절해도 대기는 계속), `VIBRATE` 추가. 상시 알림에 「끄기」 액션, 채널은 `IMPORTANCE_LOW`·무음
- **단위 테스트**: `WakeWordTest` 13개(호출어·명령 분리, 공백·조사·문장부호·오인식, 오작동 방지), `WidgetTextTest` 6개(한 줄 접기·말줄임·갱신 시각·상태 문구), `PetDragTest` 19개(톡·꾹·끌기 판정, slop, 화면 clamp, 저장된 자리 복원) — 기존 `RoomJsonTest` 31개와 함께 **69개 전부 통과**(`gradle test`)
- 버전 `4.2.0`(17), User-Agent `Linkong/4.2.0`

## v4.1.0 변경 (versionCode 15) — 오라클 방 전용 (텍스트 프로토콜 제거)
방을 워커의 **텍스트 프로토콜**(`/r/{room}/read`, `/r/{room}/send`, `# 보내기 확인값`)에서 **오라클 방 JSON API** 하나로 옮긴 빌드입니다. 이중 모드 스위치 없이 한 경로만 남겼습니다.

- **읽기 = `GET {주소}/api/rooms/{방}/messages?after={커서}&limit=100`**: 헤더는 `X-Mailbox-Key: <방 주인 열쇠>`. 앱이 말하는 `since`(도구 인자·저장 커서)는 **글 번호 커서**이므로 API의 시각 파라미터 `since`와 섞지 않고 `after`만 쓴다. 응답의 `next`(방의 최신 커서)·`more`로 다음 조회 지점을 정한다
- **보내기 = `POST {주소}/api/rooms/{방}/messages` `{"text": …}`**: 티켓(보내기 확인값) 교환·409 재시도 로직을 통째로 지웠다. 읽지 못한 상태에서도 보낼 수 있고, 방 주인 열쇠로 보낸 글은 `kind:"owner"`가 되어 방의 손님·에이전트가 주인의 요청으로 보고 답한다
- **지운 것**: `readPage()`, `parse()`, `unescape()`, `MSG_RE`, `Page.ticket`, `sendTicket`/`sendTicketAt`, `Attempt.staleTicket`. `OfficeClient`는 JSON만 다룬다
- **롱폴**: 패널은 `&wait=25`로 새 글을 기다린다. 새 글이 오면 서버가 바로 답하므로 30초 폴링보다 빠르고 요청 수는 오히려 적다. 두 요청 사이 최소 간격은 30초 → **4초**
- **역할·아바타·방 이름**: `role`이 `owner`면 오른쪽 파랑, `guest`·`plugin`·`agent`는 왼쪽, `system`은 회색 안내 한 줄. 말풍선 옆에 24~28dp 아바타(`OfficeMedia` — `GET /api/media/…`를 같은 열쇠로 받아 메모리 LRU + `filesDir/office-media` 캐시). 상태줄에는 `room_name`을 보여 준다
- **첫 읽기**: 커서가 0이면 `after=9999999999`로 방의 끝(`next`)을 먼저 물어 **최근 글부터** 보여 준다(예전에는 몇 달 전 첫 페이지가 먼저 왔다). 펫의 첫 훑어보기도 같은 경로로 커서만 배운다
- **펫 알림**: JSON `messages`에서 `@내이름`이 든 글을 멘션으로 판별해 말풍선 제목을 「나를 부름」으로 바꾼다(한글 조사는 붙어도 같은 이름, 영문·숫자가 붙으면 다른 이름)
- **설정**: 열쇠 칸이 **방 주인 열쇠(48자 hex)**와 예전 `amk_…`, `#k=…` 초대링크를 모두 받는다. 「방 고르기」 버튼(`GET /api/rooms` → 방 이름·코드 목록)을 추가했고, 「연결 확인」은 `방 이름 · 내 이름(방 주인)`을 보여 준다
- **연결 실패 안내**: 주소를 찾지 못함 / 연결 실패 / 시간 초과 / https 문제를 각각 한국어 한 줄로 구분하고, 401·403·404·409·413은 규격 5.4의 뜻으로 안내한다(서버가 준 `{"error": …}`도 함께 보여 준다)
- **데이터 이관**: 예전 텍스트 커서(`office_since`·`office_peek_since`)와 텍스트 캐시는 단위가 달라 그대로 쓸 수 없으므로 한 번만 지우고, 캐시 키를 `office_cache_v2`로 분리했다. 패널은 자기 커서(`office_panel_since`)를 따로 가져 AI의 읽음 자리를 건드리지 않는다
- **단위 테스트**: `app/src/test/java/com/taekyeong/phonelink/RoomJsonTest.kt` — JSON 파싱, `avatar_url` 유도, `more`/`hasMore`, 빈 방, 멘션 매칭, 역할별 자리, 내 글 판별, 오류 문구, 방 목록, 열쇠 형식/초대링크 파싱 31개 (`gradle test`)
- 버전 `4.1.0`(15), User-Agent `Linkong/4.1.0`
## v4.0.3 변경 (versionCode 14) — 방 읽기 429 방지 · 고정 서명
방을 읽다가 `429`를 맞으면 앱이 한동안 아무것도 못 읽고, CI가 만드는 APK마다 서명이 달라져 업데이트가 안 되던 문제를 고친 빌드입니다.

- **요청은 한 곳에서만 나간다**: `OfficeClient`가 마지막 실제 요청 시각과 429 쿨다운을 들고, AI 읽기·펫 확인·패널이 그 문을 함께 지난다. 방의 한도는 호출자가 아니라 방·열쇠 단위로 세어지므로, 한 쪽의 몰아치기가 전부를 막던 것을 없앴다
- **최소 간격 30초 · 429 쿨다운 45초**: 방이 보조(비서) 계정의 읽기를 30초에 한 번만 받아 주므로 간격을 30초로 둔다. 간격 안이거나 쿨다운 중이면 HTTP를 아예 보내지 않는다. 429에는 서버가 준 `Retry-After`를 그대로 따르고(5~120초로 제한), 없으면 45초 쉰다
- **429는 오류가 아니라 쉼**: 쿨다운 중이거나 429를 받으면 `cached(ctx)`의 마지막 목록과 "약 N초 쉬는 중, 아래는 ○○ 기준 목록" 안내를 돌려준다. 대화가 에러로 끊기지 않고, 캐시가 비었을 때만 "잠시 뒤 다시"라고 말한다
- **펫 확인 15초 → 60초**: `startRoomWatch()`가 1분에 한 번만 보고, `AgentEngine.isRunning()`이거나 30초 안에 실제 요청이 나갔으면 이번 차례는 건너뛴다(같은 한도를 두 번 쓰지 않는다)
- **첫 확인은 커서만**: 새로 설치하면 `newPosts()`가 `since=0`으로 방 처음부터 긁어 **가장 오래된 페이지**를 받고, 그 다음 확인이 몇 달 전 글을 "새 글"로 알리던 문제를 고쳤다. 이제 `GET /api/rooms/{room}/messages?after=<아주 큰 값>` 한 번으로 최신 커서(`next`)만 받아 그 자리에 세우고 아무것도 알리지 않는다
- **읽기 페이지 2장까지**: `fetch()`의 `PAGE_BUDGET`을 4 → 2로 줄였다. 두 번째 페이지는 위 간격이 지났을 때만 요청하고, 아니면 첫 페이지까지 돌려주며 다음 호출이 이어서 읽는다(더 있으면 `more`로 알린다) — 쿨다운 안의 두 번째 요청은 429로 돌아와 모든 호출을 45초 막기 때문이다
- **고정 서명 키스토어**: `app/build.gradle.kts`가 `KEYSTORE_BASE64`(또는 `KEYSTORE_FILE`)·`KEYSTORE_PASSWORD`·`KEY_ALIAS`·`KEY_PASSWORD`를 환경변수/Gradle 프로퍼티에서 읽어 release 서명을 만든다. 값이 없으면(로컬 빌드·포크 PR) 예전처럼 debug 키로 서명하므로 빌드가 멈추지 않는다. 키와 비밀번호는 저장소·로그·산출물 어디에도 남기지 않는다
- **CI가 PR에서도 돈다**: `build-apk.yml`에 `pull_request` 트리거를 추가하고, 시크릿이 있으면 `$RUNNER_TEMP`에 키스토어를 풀어 `KEYSTORE_FILE`로 넘긴다(없으면 fallback 안내만). 빌드 뒤 `apksigner verify --print-certs`로 debug/release 서명을 확인한다

## v4.0.2 변경 (versionCode 13) — 크래시 원인 확정·수정
블랙박스(v4.0.1)가 남긴 `java.lang.ClassCastException: android.view.WindowManager$LayoutParams cannot be cast to android.view.ViewGroup$MarginLayoutParams` 의 발생 지점을 코드에서 확정하고 고친 빌드입니다.

- **원인**: v4.0.0(`031d008`)에서 루미의 터치를 WebView에 직접 연결하면서 `attachPetTouch(w, lp)`에 **자식 뷰(WebView·그림 펫)와 창의 `WindowManager.LayoutParams`를 함께** 넘겼다. 손가락이 조금이라도 움직이면(탭에도 1px 이동은 들어온다) `wm.updateViewLayout(자식, 창파라미터)`가 불리고, `WindowManagerGlobal.updateViewLayout`은 실패하기 **전에** `view.setLayoutParams(windowParams)`를 먼저 실행한다. 그 결과 오버레이 `FrameLayout`의 자식이 `WindowManager.LayoutParams`를 들게 되고, 다음 measure에서 `FrameLayout.measureChildWithMargins` → `(MarginLayoutParams) child.getLayoutParams()` 가 터져 **프로세스째(액티비티+접근성 서비스) 즉시 종료**됐다. 접근성 서비스가 같은 프로세스라 앱을 열 때 루미가 다시 뜨고, 그 루미를 만지면 앱이 죽는 것으로 보였다
- **수정 1 — 창만 움직인다**: `attachPetTouch(v)`는 이제 자식의 제스처만 받고, 이동은 항상 `moveView(bubble, petParams)`(창 루트 + 창 파라미터)로 한다. 덕분에 끌어 옮기기가 실제로 동작한다(전에는 `IllegalArgumentException`이 조용히 삼켜져 창이 움직이지 않았다)
- **수정 2 — `moveView` 불변식**: `v.parent != null`(창 루트가 아님)이면 움직이지 않고 `CrashCatcher`에 한 줄만 남긴다. `updateViewLayout`은 창 루트에만 닿는다
- **수정 3 — `WindowHost`**: `WindowManager.addView`로 붙이는 루미 창의 최상위를 `FrameLayout` 대신 `WindowHost`(FrameLayout 하위 클래스)로 만들고, `onMeasure` 직전에 자식들의 `layoutParams`가 부모 타입에 맞는지 검사해 어긋난 것을 부모의 `generateLayoutParams`로 되돌린다. 같은 방식의 크래시가 어느 방향에서 다시 들어와도 measure 단계에서 막힌다
- **새 빌드는 새 기회**: `CrashCatcher.install`이 빌드(`4.0.2 (13)`)가 바뀐 것을 보면 `safe_mode`와 시작 크래시 연속 횟수를 스스로 지운다(크래시 기록 자체는 유지). 이전 빌드에서 안전 모드에 갇힌 채 업데이트해도 웹 화면·3D 루미가 정상으로 돌아온다

## v4.0.1 변경 (versionCode 12) — 크래시 전수 점검·수정
앱을 열자마자 종료되던 문제를 잡는 빌드입니다. 원인을 하나로 특정할 수 없어 **의심되는 모든 길을 막고, 다시 튕기면 이유가 폰에 남게** 했습니다.

- **검은 상자(`CrashCatcher`)**: `Application`(`LinkongApp`)에서 `Thread.setDefaultUncaughtExceptionHandler`를 가장 먼저 설치하고, 죽기 직전에 클래스·메시지·스택·시각을 `SharedPreferences`에 `commit()`으로 남긴다. 설정 맨 아래 **6. 마지막 크래시** 카드에 그대로 보이고, `크래시 내용 복사` 버튼으로 통째로 복사된다. 다음 실행에서는 토스트로 한 줄 알려 준다
- **안전 모드**: 시작하자마자 죽는 일이 두 번 연속이면 다음 실행은 **웹뷰를 아예 만들지 않고** 연다(네이티브 안전 화면 + `웹 화면 다시 켜기` 버튼). 네이티브 WebView 크래시는 코드로 잡을 수 없어서, 앱이 열리지 않는 상태를 만들지 않는 쪽을 택했다
- **비서실 WebView를 레이아웃에서 제거**: `activity_main.xml`에는 빈 `webHost`만 두고 WebView는 `ensureWeb()`이 코드로 만든다. 생성·설정·`addView` 어느 단계가 실패해도 안전 화면과 기록으로 끝나고 앱은 살아 있다. `onDestroy`에서 `stopLoading`→`about:blank`→`destroy`
- **오버레이 컨텍스트**: `OverlayController`의 `ctx`를 `svc.applicationContext`에서 **`svc`(AccessibilityService)** 로 바꿨다. `WindowManager`·WebView·`Toast`·`WindowInsets`가 모두 서비스 컨텍스트로 만들어져 `BadTokenException`·테마/리소스 크래시 경로가 사라진다
- **`updateViewLayout`/`removeView` 전면 가드**: 붙어 있지 않은 뷰(`!isAttachedToWindow`)에는 손대지 않는 `moveView()`를 만들어 모든 레이아웃 변경이 이를 지나간다. `glideTo`·`applyPetState`·`petNote`·터치 숨김/복구 전부 `try/catch`
- **스레드·코루틴**: `Bg.start()`로 감싼 스레드만 쓴다(방 확인·방 전송·방 읽기·연결 확인·모델 목록). `AgentEngine`에는 `CoroutineExceptionHandler`를 달아 코루틴 예외가 프로세스를 죽이지 않게 했다
- **서비스 연결 전면 방어**: `onServiceConnected`/`onUnbind`/`onDestroy`를 단계별 `try/catch`로 감싸고 `shutdown()` 하나로 정리한다. `registerReceiver`는 Android 13+에서 `RECEIVER_NOT_EXPORTED`를 명시
- **루미 3D 안전장치**: WebView는 서비스 컨텍스트로 만들고 `setLayerType(HARDWARE)`를 뺐다. 페이지가 끝까지 로드되지 않은 채 죽으면(`pet_web_tried` 있고 `pet_web_ok` 없음) 다음부터는 그림 펫으로 그린다. 설정에 `루미 3D (웹뷰)` 스위치 추가(끄면 조용한 그림 펫), 안전 모드에서는 자동으로 꺼진다
- **메인 화면 방어**: `setContentView`·`Prefs.migrate`·WebView·설정·버튼 연결을 각각 감싸고, 인플레이트 자체가 실패하면 손으로 만든 안내 화면을 띄운다. 2초 갱신(`refresh`)도 예외를 밖으로 내보내지 않는다

## v4.0.0 변경 (versionCode 11)
- **앱 이름 · 아이콘**: 앱 이름을 **링콩**으로 바꾸고, 루미(Lumi Orb) 모티브 아이콘을 새로 만들어 `mipmap-mdpi`~`xxxhdpi`의 `ic_launcher.png`·`ic_launcher_round.png`와 adaptive icon(foreground PNG + `#010818` 배경)에 모두 적용
- **메인 = 태경 비서실**: `MainActivity`가 비서실 웹(`https://taekyeong-office.xorud8584000.workers.dev`, 설정에 방 링크가 있으면 그 주소)을 WebView(DOM storage·JS·쿠키 허용)로 꽉 채운다. 위에는 얇은 흰 헤더(후보 A): `링콩 · 태경 비서실` + 상태 점(초록 활성 / 주황 일시정지 / 회색 권한 없음) + 오늘 API 비용 + ⏸/▶ + ⚙️
- **설정 패널**: 접근성·오버레이 상태, Gemini 키·모델, 태경비서실 주소/방 코드/방 열쇠, 펫 산책 ON/OFF, `📊 Gemini API 사용량 · 예상 금액` 상세 카드, 금융 가드 기록
- **오버레이 UI = 후보 A**: 흰 배경(#FFFFFF) · 연한 채팅 영역(#F8FAFC) · 내 말풍선 파랑(#3B82F6, 흰 글씨) · AI 말풍선 흰색(#E2E8F0 테두리) · 둥근 모서리(창 20dp, 말풍선 16dp). **고정 명령 칩 4종 제거**. 상단은 `[🤖 AI | 🏢 비서실]` 세그먼트 + `⏸` + `×`만
- **타이머·지문 잠금 제거**: `Gate`는 `Prefs.isPaused` 하나만 본다. `unlock_minutes`/`unlock_until`/`stopped`/`eye_on`/`control_on` 키는 `paused_migrated_v5` 이관에서 지운다. 화면 꺼짐은 펫 애니메이션·방 폴링만 멈추고 권한은 그대로다
- **속도**: `ScreenShotter` 512px/JPEG 45/`MIN_INTERVAL_MS` 280ms, `captureForVision` 대기 20ms, 가이드에 "방금 읽은 화면을 겹쳐 읽지 말고 바로 다음 동작"을 명시
- **방 새 글 확인**: `OfficeClient.newPosts()`가 AI의 읽음 위치(`office_since`)와 분리된 `office_peek_since`로 15초마다 확인하고, 내가 쓴 글은 빼고 알린다

## v3.2.0 변경
- **자연스러운 비서 말투**: `temperature` 0.2 → 0.7. `ai_guide.txt` 맨 앞 정체성을 "대표님(태경 님)의 유능하고 밝은 비서 금콩"으로 다시 썼다. 평소에는 자연스럽게 대화하다가 폰 조작을 시킬 때만 조용히 도구를 쓴다. 보고서체·같은 문구 반복 금지
- **기계적 로그 제거**: 채팅창에 `▶ 화면 읽기`, `↳ 화면 읽기 · 항목 74개 + 사진`, `▶ (x, y) 누르기`를 쌓지 않는다. 진행 중인 동작은 상단 상태줄에 "화면 보는 중…", "'체험단' 누르는 중…" 한 줄로만 표시되고 6초 뒤 스스로 사라진다. 채팅에는 주인 말·AI의 자연스러운 대답·결과·실제 오류/멈춤 이유만 남는다
- **질문 턴의 도구 물리 차단**: "왜 멈춘거야"·"뭐해"·"왜 안 돼"·"어떻게 됐어"처럼 실행 동사가 없는 상태·이유 질문은 `GeminiClient.generate(disableTools = true)`로 `toolConfig.functionCallingConfig.mode = "NONE"`을 실어 보내고, 첫 턴 스크린샷도 생략한다. 잠금·정지 중에 물으면 모델을 부르지 않고 바로 한 줄로 답한다
- **직전 멈춤 이유 주입**: `AgentEngine.lastStopReason`에 "해제 시간 만료로 자동 잠금"·"정지 버튼"·"금융 앱 차단: …"·"화면이 꺼져서 자동 잠금"·"정상 완료"를 기록하고, 질문 턴의 컨텍스트에 짧게 함께 넣어 AI가 이유를 지어내지 않게 했다
- **속도**: `captureForVision` 대기 120→40ms, `ScreenShotter.MIN_INTERVAL_MS` 450→340ms(+10ms 여유), `wait_seconds`가 `Double`을 받아 0.3~5.0초(예: 0.5초) 지원. 가이드도 "보통은 기다리지 말고 바로 다음 동작"으로 수정
- **창·팝업·터치 안전성**: `frontApp()`이 `TYPE_APPLICATION`만 보던 것을 고쳐, 우리 앱 오버레이 창·키보드·systemui만 건너뛰고 최상위 가시 창을 읽는다(권한 허용 팝업 `com.android.permissioncontroller`, 공유 시트, 다른 앱 다이얼로그 포함). 설정 화면이 활성일 때는 종전 안내 유지. `withOverlayOutOfTheWay`는 `finally`에서 반드시 복구하고, 오버레이 쪽에도 5초 안전 복구 타이머를 두어 영구 터치 불가를 막았다
- **해제 기본 30분 + 계속 유지 + 화면 꺼짐 잠금**: 기본 30분, 선택지 30분·60분·3시간·계속 유지(0 = `Long.MAX_VALUE`). `unlock_migrated_v4`로 30분 미만 값은 한 번 30으로 올린다(0은 그대로). `ACTION_SCREEN_OFF` 리시버가 화면이 꺼지는 즉시 `Gate.lock` + `AgentEngine.stop`(서비스 `onUnbind`/`onDestroy`에서 해제)
- **API 사용량·예상 금액 카드**: `usageMetadata`(`promptTokenCount`·`candidatesTokenCount`·`thoughtsTokenCount`·`cachedContentTokenCount`)를 응답마다 집계해 오늘(로컬 날짜가 바뀌면 자동 0부터)과 누적 입력/출력 토큰, 모델별 1M 토큰 단가표로 계산한 예상 USD·KRW(1,400원/$)를 앱 하단 카드에 표시하고 초기화 버튼을 둔다. "공식 단가 기반 추정치 · 무료 티어면 실제 과금 0원" 안내 포함

## v3.1.0 변경
- **오버레이가 떠 있어도 밑의 앱을 그대로 조작**: `PhoneLinkAccessibilityService.frontApp()`이 `rootInActiveWindow`가 이 앱(패널·배지·버블)일 때 `windows`에서 `TYPE_APPLICATION`이면서 다른 패키지인 **보이는** 창을 찾아 그 `root`/패키지로 읽고 누른다. 설정 화면만 떠 있어 밑에 앱이 없을 때만 "지금 앞에 금콩 링크 창이 있습니다" 안내. 보내기 직후에는 `inputView.clearFocus()` + 패널 윈도우에 `FLAG_NOT_FOCUSABLE`을 다시 걸어 키보드와 포커스가 밑 앱으로 즉시 돌아가고, 입력칸을 누르면 포커스를 다시 가져온다
- **제스처가 패널에 먹히지 않음**: `tap`·`swipe`·`drag`(그리고 `click_node`의 좌표 폴백)를 보내는 동안 배지·버블·패널을 `FLAG_NOT_TOUCHABLE`로 잠깐 내려 터치가 밑 앱으로 통과하게 하고, 끝나면 각 창의 원래 플래그로 복구한다(깜빡임 없음)
- **비밀번호 화면 오인 수정**: `ScreenReader.isSensitive`는 ① `isPassword` ② 클래스명에 `password` ③ **편집 가능한 입력칸**의 텍스트/설명/힌트에 비밀번호·OTP·카드·CVC ④ 화면 어딘가에 보안키패드가 있을 때만 참. 카톡방·쇼핑몰의 "비밀번호 찾기" 같은 안내 문구로 스크린샷이 막히지 않는다
- **토큰·속도**: 오래된 `get_screen_state` 응답은 최근 2개만 노드 목록을 유지하고 나머지는 `nodes_omitted` 스텁으로 경량화(`AgentEngine.pruneOldScreenReads`). 화면 JSON에서 빈 레이아웃 노드·2px 미만 조각·같은 사각형의 중복 라벨을 생략. 스크린샷 긴 변 640px·JPEG 50%
- **thinking**: `gemini-4-*`/`gemini-3*`는 `thinkingLevel=low` 유지, `gemini-2.5` 계열은 `thinkingBudget=128`(2.5-pro의 최소값)로 묶어 무제한 thinking으로 느려지는 것을 막는다. 모델이 `thinkingConfig`를 거부(400)하면 그 요청만 없이 재시도하고 기억
- **세로 스크롤**: 화면 높이 30% 이상을 덮는 스크롤 뷰만 골라(가장 큰 것) 스크롤하고, 없으면 화면 중앙 스와이프로 폴백 — 상단 배너·카테고리 칩에서 헛도는 문제 해결. 좌우는 너비 기준 같은 규칙
- **웹뷰 글자 입력**: `ACTION_SET_TEXT`가 실패하면 클립보드에 넣고 `ACTION_PASTE`로 폴백(비밀번호·OTP 입력칸은 제외, 주인 클립보드는 잠시 뒤 복구)
- **금융 가드 보강**: `com.kakaobank`·`com.samsung.android.monimo`·`com.bccard.paybooc`·`com.nhn.android.pay`·`com.dunamu.exchange`(업비트)·`com.btckorea.bithumb`(빗썸)·`kr.co.coinone.android`(코인원) 추가
- **방 열쇠 안내**: `ams_`(공간 관리 열쇠)를 넣으면 "공간 관리 열쇠(ams_)가 아닌 태경비서 방 참여자 열쇠(amk_...)를 넣어 주세요"로 안내, `amt_`(보내기 확인값)도 구분. `amk_…`가 든 초대링크 전체를 붙여넣어도 키만 추출(기존 `OfficeKey.parse` 유지)
- **해제 한 번으로 보기+제어**: 생체 해제(`Gate.unlock`)가 끝나면 자동으로 `Prefs.setEyeOn(true)`·`Prefs.setControlOn(true)`를 함께 켜, 스위치를 두 번 더 누를 필요 없이 바로 동작한다. `눈 끄기`·`제어` 스위치는 비상용으로 그대로 남아 있다(잠금·정지 시에는 종전대로 둘 다 꺼짐)

## v3.0.0 변경
- **미니미 캐릭터**: 시계 사진에서 SD 메카 로봇만 추출해 배경 투명 PNG(`res/drawable-nodpi/minimi_robot.png`, 256×256)로 만들고, 기존 동그란 "금" 글자 버블을 68dp 미니미로 교체. 상태 점만 모서리에 유지
- **🎤 음성 입력**: `RECORD_AUDIO` 권한 + `SpeechRecognizer`(ko-KR). 인식 결과는 입력칸에 채워 주인이 확인 후 보낸다. 앱 설정에 마이크 권한 버튼과 상태 표시
- **오버레이 리디자인**: 미니미 아이콘·연결/해제 상태·닫기·눈 토글, 투명도 슬라이더(30~100%, `Prefs` 저장, 실시간 반영), 우측 하단 크기 조절 핸들(드래그·탭 접기)
- **태경비서방 양방향**: 패널에서 방 글을 말풍선으로 읽고, 주인이 쓰고 `보내기`를 누를 때만 `GET {base}/r/{room}/send?k=…&c=…&text=…`로 전송. `# 보내기 확인값(amt_v2_…)`은 `OfficeClient` 메모리에만 두고 AI(`AgentEngine`/`ToolExecutor`)에는 전달하지 않는다. 만료된 확인값은 방을 한 번 다시 읽어 새 값으로 **한 번만** 재시도(실패한 전송은 글이 올라가지 않으므로 중복 없음)
- **금융 가드 기록 카드**: 최근 20건 차단 기록을 `Prefs`에 JSON으로 저장하고 앱 화면에 표시(같은 앱·같은 사유 5초 내 중복은 한 건)
- **비밀번호·OTP 마스킹/캡처 차단**: `ScreenReader`가 `isPassword`·비밀번호/OTP/보안키패드 화면을 감지해 텍스트를 `[PROTECTED]`로 바꾸고, `ScreenShotter`가 캡처 자체를 거부(이유를 도구 결과 `privacy`에 기재)
- **해제 시간**: 5·10·15·30·60분

## v2.1.0 변경
- **태경비서방 연동(오라클 방 JSON API)**: 방에 올린 미신청 목록을 읽어 그 목록의 상품만 신청한다(`fetch_office_messages`). 읽기는 `GET /api/rooms/{방}/messages?after={커서}`, 쓰기는 `POST /api/rooms/{방}/messages`(패널의 「보내기」만), 방 목록은 `GET /api/rooms`이며 셋 다 `X-Mailbox-Key: <방 주인 열쇠>` 헤더 하나로 인증한다. 열쇠는 폰에만 저장되고 이 저장소에는 들어가지 않는다
- **오버레이 프리셋**: `📋 방 목록 신청` 추가(태경비서방 목록 → 지금 열린 앱에서 그 상품만 신청, 유료 결제는 멈춤)
- **속도**: `gemini-4-*`·`gemini-3*` 요청에 `thinkingConfig.thinkingLevel=low`. 모델이 이를 거부해 400을 내면 그 요청만 `thinkingConfig` 없이 다시 보내고, 거부 사실을 기억해 다음부터는 처음부터 뺀다. 스크린샷 긴 변 1024→**768px**, JPEG 품질 72→**60%**
- **티키타카**: 진행 중에 주인이 말을 걸면 `⏳ 아직 진행 중입니다`로 튕기지 않고 하던 루프를 그 자리에서 멈춘 뒤 새 말부터 처리한다(이전 루프는 기록을 덮어쓰지 않는다). 가이드에 말투(로봇 보고서체 금지)·짧은 말/구어체/오타 의도 파악 규칙 추가

## v2.0.0 변경
- **비전**: `AccessibilityService.takeScreenshot`(Android 11+)로 화면을 캡처해 `inlineData`(image/jpeg)로 함께 전송. 긴 변 1024px·품질 72%로 축소, 캡처 직전 오버레이(배지·버블·채팅창)는 잠깐 숨겼다가 그대로 복원. 잠금 중이거나 금융 앱이면 캡처 자체를 하지 않음
- **400 안전장치**: 사진은 ① `functionResponse.parts` → ② `functionResponse` 옆(같은 user 턴) → ③ 사진 없이 글자만, 순서로 시도하고 API가 거부한 방식은 기기에 저장해 다시 쓰지 않음. 캡처 실패(보안 창·레이트리밋)는 조용히 글자만으로 진행
- **화면 읽기 강화**: 노드 상한 140 → **350**, 항목마다 `b`=[left, top, right, bottom]·중심 `xy`·화면 해상도 제공
- **연속 작업**: `wait_seconds(1~5)` 도구 추가, `MAX_STEPS` 30 → **60**, `MAX_TURNS` 40 → **90**
- **자기 교정**: 같은 버튼·좌표를 3번째 누르려 하면 앱이 거부하고 "다른 경로로" 힌트를 돌려줌. 가이드에 매 단계 판단 한 줄, 신청완료·마감 건너뛰기, 옵션·동의 시트 한 번에 끝내기 규칙 추가
- **모델**: 기본 `gemini-4-hydrogen`, 선택지 `gemini-4-neon`·`gemini-4-hydrogen`·`gemini-4-carbon`·`gemini-3.5-flash-lite`·`gemini-2.5-pro`. 404/403이면 `gemini-4-hydrogen` → `gemini-3.5-flash-lite` 순으로 자동 폴백하고 성공한 모델을 저장
- **오버레이 프리셋 칩** 3종 추가

## v1.1.1 변경
- 무료 체험단(카카오 선물하기·무신사·네이버+·쿠팡)·무료 이벤트 응모·리뷰 작성을 금지 대상에서 명확히 제외. 금지는 **금융 앱 본체**와 **실제 돈이 나가는 유료 결제·송금**뿐이며, AI가 스스로 "보안 정책"을 만들어 멈추지 않도록 가이드에 기준(돈이 나가는가)을 명시
- `FinanceGuard`에 쇼핑·메신저 앱 예외 목록 추가(오차단 방지)
- Gemini 400 `functionResponse turn` 오류 수정: 요청마다 히스토리 턴 순서를 검증·정규화(`AgentEngine.sanitize`), 한 턴의 모든 `functionCall`에 응답을 하나의 턴으로 묶어 회신, 중단·오류 시 미완결 턴 롤백, 400이면 히스토리 정리 후 1회 재시도(그래도 실패하면 현재 명령만 남기고 새로 시작), 오래된 턴은 단계 경계에서만 잘라 페어가 깨지지 않게 함

## 설치
1. `Actions` 빌드의 아티팩트에서 `app-debug.apk`(또는 `app-release.apk`) 다운로드
2. 폰에서 "출처를 알 수 없는 앱" 허용 후 설치
3. 앱 실행 → Gemini API 키 입력·저장 → 접근성 설정에서 "금콩 링크" 켜기 → "다른 앱 위에 표시" 허용
4. 생체 해제 → 눈/제어 켜기 → 미니미 버블을 눌러 명령(또는 🎤로 말하기)
