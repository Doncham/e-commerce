# Order / Payment State Transition

코드(`Order`, `Payment`, `PaymentConfirmCompleteService`) 기준입니다.

## Order

상태: `DRAFT`, `PAYMENT_PENDING`, `PAID`, `PARTIAL_CANCELED`, `CANCELED`

| Current | Event | Next | 코드 |
|---|---|---|---|
| DRAFT | 결제 준비 (`applyPaymentPreparation`) | PAYMENT_PENDING | |
| PAYMENT_PENDING | 포인트/쿠폰만 바꿔 결제 재준비 | PAYMENT_PENDING | 금액만 갱신 |
| PAYMENT_PENDING | 결제 성공 | PAID | `paid()` |
| PAYMENT_PENDING | PG 확정 실패 / 만료 | DRAFT | `reopenDraft()` — 다시 결제할 수 있도록 되돌림 |
| PAYMENT_PENDING | 주문 내용 변경 (결제 READY → RESET) | DRAFT | `reopenDraft()` |
| PAID | 부분 취소 | PARTIAL_CANCELED | `applyCancelResult(false)` |
| PAID / PARTIAL_CANCELED | 전액 취소 | CANCELED | `applyCancelResult(true)` |

- `reopenDraft()`는 `PAYMENT_PENDING`일 때만 `DRAFT`로 되돌린다. 다른 상태에서는 아무 일도 하지 않는다.
- 주문의 `FAILED` 상태와 `Order.failed()`는 쓰지 않아 코드에서 주석 처리했다. 결제가 실패해도 주문은 `DRAFT`로 돌아가 같은 주문으로 다시 결제할 수 있다. (실패 이력은 Payment의 `FAILED`에 남는다.)

## Payment

상태: `READY`, `CONFIRMING`, `RESET`, `EXPIRED`, `SUCCESS`, `FAILED`, `PARTIAL_CANCELED`, `CANCELLED`

| Current | Event | Next | 코드 |
|---|---|---|---|
| (없음) | 결제 준비 | READY | `createReady` |
| READY | 승인 시작 (PG 호출 직전 커밋) | CONFIRMING | `startConfirm` |
| CONFIRMING | PG 성공 | SUCCESS | `paymentSuccess` |
| CONFIRMING | PG 확정 실패 | FAILED | `failed` |
| CONFIRMING | PG가 만료로 응답 | EXPIRED | `expired` |
| CONFIRMING | Timeout / 결과 불명 | CONFIRMING | 상태 유지, reconcile 스케줄러가 다시 조회 |
| READY | 주문 내용 변경 | RESET | `resetForOrderChange` |
| READY / RESET / FAILED / EXPIRED | 다시 결제 준비 | READY | `prepareAgain` |
| SUCCESS | 부분 취소 | PARTIAL_CANCELED | `applyCancel` |
| SUCCESS / PARTIAL_CANCELED | 전액 취소 | CANCELLED | `applyCancel` |

- `CONFIRMING` 상태에서는 다시 결제를 준비할 수 없다 (`PAYMENT_CONFIRMING` 오류). PG에서 이미 성공했을 수 있기 때문이다.
- PG 확정 실패/만료로 결제가 끝나면 재고·포인트 예약도 같은 트랜잭션에서 해제한다.

## 미구현 / 주의

- **READY 만료 처리가 연결되어 있지 않다.** `Payment.isExpiredAt`(READY가 유효기간을 넘겼는지)과 `expireReady`가 있지만 호출하는 곳이 없다. 더구나 `expireReady`는 `CONFIRMING`일 때만 동작하도록 되어 있어, 주석("READY 유효기간 만료")과 조건이 어긋난다. 현재 `EXPIRED`는 `CONFIRMING`에서 PG가 만료로 응답했을 때만 도달한다.
