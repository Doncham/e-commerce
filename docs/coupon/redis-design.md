# Redis 설계

선착순 쿠폰이 Redis에 저장하는 데이터와 Lua 스크립트의 규칙을 정리한 참조 문서입니다.

## 키

| 키 | 타입 | 내용 |
|---|---|---|
| `coupon:{id}:req` | ZSET | member = userId, score = 요청 상태 |
| `coupon:{id}:quantity` | String | 발급 한도. 시작 API가 설정한다 |
| `coupon:event:keys` | ZSET | member = couponId, score = **종료 시각(epoch ms)**. TTL 없음 |

키 이름은 `CouponRedisKeys`, 복구 대상 목록은 `ActiveCouponRegistry`, 신청·수량 접근은 `CouponRequestRedisStore`가 맡는다.

## 요청의 score

| score | 의미 |
|---|---|
| `1` | 발급 완료 |
| 접수 직후 | 접수 시각 (ms, Redis 서버 시간) |
| 선점 이후 | 임대 만료 시각 = 선점 시각 + 10초 (ms, Redis 서버 시간) |

"완료가 아닌 요청"은 `score ≥ 2`로 한 번에 조회할 수 있다.

## 접수: `coupon-apply.lua`

```
KEYS  = [reqKey, quantityKey, eventKey]
ARGV  = [userId, couponId]
```

위에서부터 순서대로 판단하고, 처음 걸린 항목에서 끝낸다.

| 순서 | 조건 | 코드 | `CouponApplyResult` |
|---|---|---|---|
| 1 | 수량 키가 없음 | 4 | `QUANTITY_NOT_INITIALIZED` |
| 2 | 목록에 종료 시각이 있고 Redis 시각이 그보다 큼 | 5 | `ENDED` |
| 3 | 신청 수 ≥ 수량 | 3 | `SOLD_OUT` |
| 4 | 이미 신청한 유저 | 2 | `DUPLICATE` |
| 5 | 신청 기록 (score = 접수 시각) | 1 | `ACCEPTED` |

- 목록에 없는 쿠폰은 2번(종료 검사)만 건너뛴다.
- 같은 ms는 접수를 허용한다 (`>` 비교).
- 이 밖의 값은 `NULL_RESULT`, `UNKNOWN`으로 변환되어 예외로 처리한다.

## 선점: `coupon-claim.lua`

```
KEYS  = [reqKey]
ARGV  = [leaseMillis=10000, limit=100, delayMillis=60000]
```

```
2 ≤ score ≤ (Redis 현재 시각 − 60초) 인 요청을 limit개 가져온다
가져온 요청의 score를 (Redis 현재 시각 + 10초)로 바꾼다
```

두 동작이 **하나의 Lua 안**에서 일어나므로 두 워커가 같은 요청을 동시에 가져가지 못한다.

### 시간 예시
```
t = 0초     접수          score = 0
t = 60초    선점 가능     워커 A가 선점, score = 70
t = 60~130초 워커 B가 조회해도 제외 (score 70 > 현재 − 60초)
t = 130초   A가 처리하지 못했다면 다시 선점 가능
```

선점 후 다시 선점될 때까지는 **약 70초**(임대 10초 + 지연 60초)가 걸린다. 지연을 접수 시점의 score에 넣지 않고 조회 조건에 둔 결과다.

## 이벤트 목록: `coupon:event:keys`

접수 Lua(종료 판단)와 워커(복구 대상 조회, 정리 대상 조회)가 같은 ZSET을 쓴다.

| 동작 | 호출 |
|---|---|
| 시작 | `register(couponId, endAtMillis)` — 다시 호출하면 종료 시각만 갱신 |
| 복구 대상 조회 | `getActiveCouponIds()` — 전체 member |
| 정리 대상 조회 | `findEndedBefore(threshold)` — score ≤ threshold (하한 없음) |
| 정리 | `remove(couponId)` |

숫자가 아니거나 0 이하인 member는 건너뛰고 로그를 남긴다. 한 값이 다른 쿠폰의 복구를 막지 않게 하려는 것이다.

## 정리 조건

워커가 매초 확인한다. 아래를 모두 만족하는 쿠폰만 정리한다.

1. `종료 시각 + 10분 < 지금` (앱 `Clock` 기준)
2. `ZCOUNT reqKey 2 +inf == 0` — 미완료 요청 없음

정리 순서는 **신청·수량 키에 TTL 7일 → 목록에서 제거**다.

## 시계

| 용도 | 시계 |
|---|---|
| 접수 시각, 선점 판단, 종료 판단 | Redis `TIME` (ms) |
| 정리 유예(분 단위) | 앱 `Clock` (UTC) |
| 쿠폰 `startAt/endAt` | KST로 해석해 epoch ms로 변환 |

접수·선점·종료는 한 곳(Redis)의 시계로 비교해 서버가 여러 대여도 기준이 같다.
