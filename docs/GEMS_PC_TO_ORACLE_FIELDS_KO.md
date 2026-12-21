# GEMS PC → 오라클 추가 전송 필드 (금콩/링콩 앱 v5.0.5 기준)

앱은 `GET /api/gems/snapshot`의 `sections.system`을 읽는다. `rule_diagnostics`(version 1)까지 반영한 뒤에도
아래 항목이 아직 비어 있거나 추정으로만 표시된다. PC가 `POST /api/gems/snapshot`의 `sections.system`에
해당 키를 추가로 보내면 앱이 별도 배포 없이 바로 채운다(서버는 system 섹션의 하위 키를 병합한다).

## 1. 이미 연동된 것 (참고)

| 위치 | 앱 화면 | 비고 |
|---|---|---|
| `sections.system.rule_diagnostics.version/ day / published_at / invalid_records` | 매수 진행 · 자료 준비 현황 | version 1만 지원. 없거나 다른 버전이면 `미연동` |
| `rule_diagnostics.summary.{all,precheck,review}` | ① 매수 진행 현황 | count·symbols·avg_ms·p50_ms·p95_ms·max_ms·over_40s·api_*·refresh_*·history_*·missing_symbols·sent·unknown_sent·reasons |
| `rule_diagnostics.venues.{KRX,NXT}` | ① 매수 진행 현황 | summary와 같은 필드. null과 0을 구분 |
| `rule_diagnostics.readiness` | ② 자료 준비 현황 | `counts`·`pct`(0~100, 다시 곱하지 않음) 9종, `current`·`at`, `opening`·`partial_or_missing`·`missing_all`·`recovering`·`requests`·`current_wait_ms`·`max_wait_ms`·`worker_error`·`worker_idle_sec`·`trade_sec`·`quote_sec`·`ready`·`reasons`·`priorities`·`account` |
| `rule_diagnostics.recent[]` (최대 30) / `reviews[]` (최대 50) | ③ 종목별 매수 심사 내역 | at·symbol·venue·stage·strategy·total_ms·queue_ms·attempts·api_count·api_wait_ms·api_max_wait_ms·api_response_ms·history_requests·refresh_count·reason·sent·missing·api[]·refresh[] |
| `rule_diagnostics.history` | ⑤ 전체 심사 이력 검색 | columns·total·included·truncated·rows_zlib_base64(압축 해제 상한 8,000,000바이트) |
| `sections.system.system.{runner,live,start_pending,stage,next_start_at,emergency_stop,blockers,report,scope,pc_time}` | 9상태 실거래 표시 | 실거래 가동 판단은 이 값만 쓴다(진단 발행 시각으로 판단 금지) |

## 2. 추가로 보내 줄 것 (아직 미연동·확인 불가)

### 2-1. `sections.system` → `buy_progress[]` 행에 상세 필드 추가

현재 `buy_progress[]`에는 `symbol, name, state, status, phase, entry_allowed, buy_low, buy_high, scores, score, qty_status, qty_reason, first_qty, total_qty, reference_price, price_basis, review_id, day`가 있다.
아래 키들이 추가되면 「매수 진행」 화면의 종목별 10단계 진행·소요시간·차단 사유·마지막 통과 단계가 바로 채워진다.

| 키 | 타입 | 의미 / 예 |
|---|---|---|
| `block_code` | string \| null | 차단 코드. 예: `R3_RULE_NEWS_STALE`, `CONDITION_INVALID`, `MISSING_INPUTS`, `STALE_QUOTE`, `STALE_ACCOUNT`, `QUEUE_TIMEOUT`, `REVIEW_TIMEOUT`, `API_TIMEOUT`, `API_RATE_LIMIT`, `RISK_REJECTED`, `SURGE_600_CONFIRMED`, `DUPLICATE_ORDER`, `INSUFFICIENT_CASH` |
| `block_reason` | string \| null | 사람이 읽는 사유(선택). 없으면 앱이 `block_code`를 한국어로 매핑한다. |
| `elapsed_ms` | number \| null | 심사 소요시간(밀리초). 예: `31261.609` → 앱 표시 `31.26초` |
| `last_passed_stage` | string \| null | 마지막으로 통과한 단계 이름. 예: `자료 준비` |
| `blocked_stage` | string \| null | 차단된 단계 이름. 예: `뉴스·공시 확인` |
| `stage` 또는 `current_stage` | string \| null | 현재 진행 중인 단계 이름/번호(1~10 또는 이름) |
| `stages` | array \| null | 단계별 상세. 각 원소: `{ "index": 1..10(선택), "label": "종목 포착", "status": "DONE"\|"CURRENT"\|"BLOCKED"\|"PENDING"\|"UNKNOWN", "elapsed_ms": 1234, "detail": "...", "at": "ISO" }` |

10단계 순서: `종목 포착 → 매수 조건 확인 → 자료 준비 → 뉴스·공시 확인 → 계좌 확인 → 수량 산정 → 주문 직전 검증 → 주문 전송 → 증권사 접수 → 체결`
(앱: `GemsOps.BUY_STAGES`)

### 2-2. `sections.system.system` → 실거래 보조 필드

| 키 | 타입 | 의미 |
|---|---|---|
| `new_entry_blocked` | boolean \| null | `runner == "ACTIVE"` 이면서 신규 진입이 제한된 상태인지. true 이면 앱 상태가 `🟡 가동 중·신규 매수 제한`이 된다. 없으면 `blockers` 문자열로 추정한다. |
| `new_entry_allowed` | boolean \| null | (`new_entry_blocked` 대신 쓸 수 있음. false → 제한) |
| `alerts[]` | array | 시작 실패 시 `{"event":"시작 실패","time":"ISO"}` 처럼 기존 형식 유지 — 상태 라벨 `🔴 시작 실패 · {원인}`의 원인으로 쓴다. |

### 2-3. `sections.system.account.account` → 계좌 대조

| 키 | 타입 | 의미 |
|---|---|---|
| `reconciled` | boolean | 계좌·원장 대조 완료 여부. 현재 스냅샷은 `null`이라 앱이 `계좌 대조 미확인 · 확인 불가`로 표시한다. |

### 2-4. `sections.system.capital` → 자금 필드

현재 스냅샷은 `cost`만 있고 나머지가 `null`이다. 계좌 대조 후 아래가 채워지면 앱 「운영 현황」·「보유 종목」의 자금 카드가 `--` 대신 실제 값이 된다.
`funded_krw`, `buying_power`, `capital_limit`, `invested_krw`, `reserved`, `total_equity`, `unrealized_pnl`, `observed_at` (모두 KRW 정수 / ISO 시각)

### 2-5. 실거래 제어 응답 `POST /api/v1/swing/control` (집 PC) — 400 거절 형식

앱은 오라클 `POST /api/gems/control`을 거쳐 PC에 `{"action":"start"|"stop"}`만 보낸다.
운영 승인 기간 전 즉시 시작 거절 등 400 응답에 아래 키가 오면 앱이 그대로 사람 말에 붙인다.

```json
{"ok": false, "code": "APPROVAL_TIME", "reason": "운영 승인 기간 전입니다", "error": "원문 상세(선택)"}
```

`code: "APPROVAL_TIME"` 이면 앱이 `운영 승인 기간 전입니다 · 지금은 즉시 시작할 수 없고 예약된 자동 시작 시각을 기다려야 합니다 (APPROVAL_TIME)` 형태로 표시한다.
(자동 시작 예약은 `system.system.next_start_at`으로 표시하며, 예약 기능과 즉시 시작 기능은 따로 안내한다.)
