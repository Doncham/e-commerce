# E-Commerce Service Architecture

요청은 Spring 앱으로 들어오고, 데이터는 MySQL(쓰기 1대 + 읽기 복제본 2대)에 저장됩니다.
Redis는 캐시와 선착순 쿠폰 접수에 쓰고, 비동기 후속 처리는 **DB 아웃박스 + 스케줄러**가 맡습니다.
(메시지 브로커는 사용하지 않습니다.)

```mermaid
flowchart LR
  Client[Users] --> App[Spring App]

  App --> Primary[(MySQL Primary)]
  App --> Replica[(MySQL Replica x2)]
  Primary -. 복제 .-> Replica
  App --> Redis[(Redis)]
  App --> PG[(Toss Payments)]

  Scheduler[Scheduled Jobs in App] --> Primary
  Scheduler --> Redis
  Scheduler --> PG

  App -. metrics .-> Prom[Prometheus] --> Grafana[Grafana]
```

로컬 실행 구성은 `docker-compose.yml`(MySQL, ProxySQL, Redis, Prometheus, Grafana)에 있습니다.
Nginx, AWS 배포, CI 파이프라인은 이 레포에 정의되어 있지 않습니다.

---
## 비동기 처리: 아웃박스 + 스케줄러

결제 확정 같은 핵심 트랜잭션 안에서 **이벤트 행을 DB에 함께 저장**하고, 별도 스케줄러가 꺼내 처리합니다.
트랜잭션이 커밋되면 이벤트도 반드시 남기 때문에, 후속 처리가 유실되지 않습니다.

| 이벤트 (`EventType`) | 하는 일 |
|---|---|
| `PAYMENT_COMPLETION_GIVE_POINT` | 결제 완료 후 포인트 적립 |
| `POINT_CHARGED` | 포인트 충전 후속 처리 |
| `ORDER_PAID_POPULAR_INCREMENT` | 인기 상품 집계 증가 |

- `OutboxScheduler`가 1초마다 `PENDING` 이벤트를 처리합니다.
- 데드락·락 타임아웃 같은 일시적 오류는 재시도합니다. 간격은 지수 백오프(1초 × 2^n, 최대 5분, 지터 포함)이고, 최대 10회까지입니다.
- 그 밖의 예외이거나 재시도를 모두 쓰면 `FAILED`로 남습니다. 별도 DLQ나 알람은 없습니다.
- 포인트 적립이 유니크 제약으로 중복 감지되면 실패가 아니라 "이미 처리됨"으로 보고 `PROCESSED`로 바꿉니다.

## 결제 결과 확정: Reconcile 스케줄러

PG 승인 호출이 timeout 등으로 결과를 알 수 없으면 결제를 `CONFIRMING`으로 두고, `PaymentReconcileScheduler`(1초 간격)가
PG에 결제 상태를 조회해 `SUCCESS`/`FAILED`로 확정합니다. 상세 규칙은 [`adr/005-pg-Flow.md`](adr/005-pg-Flow.md)와
[`order-payment/`](order-payment/)를 참고하세요.

## 그 밖의 스케줄러

| 작업 | 주기 | 내용 |
|---|---|---|
| `PopularProductScheduler` | 10분마다 | 인기 상품 갱신 (`refreshTopProducts`) |
| `PopularRankMidnightJob` | 매일 00:00:05 (KST) | 일간 상품 판매량 재집계 |
| `FirstComeCouponWorker` | 1초마다 | 선착순 쿠폰 복구·정리 ([상세](coupon/README.md)) |

---
## Redis 사용 용도

1. **인기 상품 캐시/랭킹**
   - 기간별 인기 상품 응답을 JSON으로 TTL 캐시합니다 (`ProductService`).
   - 인기 랭킹 점수를 Redis에 기록합니다 (`PopularRankRedisWriter`).

2. **선착순 쿠폰 접수**
   - Lua 스크립트로 수량·중복·종료를 한 번에 판단하고, 요청은 ZSET에 기록합니다.
   - 키 구조와 규칙은 [`coupon/redis-design.md`](coupon/redis-design.md)에 있습니다.

3. **일반 쿠폰 발급 락**
   - `RedissonCouponLockExecutor`가 Redisson 분산 락으로 동시 발급을 직렬화합니다.

재고와 포인트는 Redis가 아니라 **MySQL이 진실**이며, 비관적 락(`SELECT ... FOR UPDATE`)으로 동시성을 제어합니다.
