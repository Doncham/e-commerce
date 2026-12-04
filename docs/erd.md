# ERD

JPA 엔티티를 기준으로 MySQL 테스트 DB에 생성한 스키마를 옮긴 문서입니다. 테이블, 컬럼, 키, 인덱스는 생성된 결과와 같습니다.

- 실선: DB 외래 키
- 점선: 컬럼에 ID만 저장하는 논리 참조 (DB 외래 키 없음)
- `created_at`, `updated_at`(`datetime(6)`)은 JPA Auditing이 채웁니다. 다이어그램에서는 생략했습니다.
- 선착순 쿠폰의 접수·대기열은 Redis에 있습니다. [docs/coupon](coupon/README.md)을 참고하세요.

## 주문·결제·재고

```mermaid
erDiagram
    users {
        bigint id PK
        varchar name
        varchar email UK
    }
    orders {
        bigint id PK
        bigint user_id FK
        varchar shipping_zipcode
        bigint coupon_discount_total
        bigint item_total
        bigint payment_amount
        bigint point_used_total
        varchar shipping_phone
        varchar shipping_receiver
        varchar shipping_address
        varchar memo
        varchar order_session_id
        enum status
    }
    order_product {
        bigint id PK
        bigint applied_coupon_id
        bigint order_id FK
        bigint payment_cancel_id FK
        bigint product_id
        bigint allocated_coupon_discount
        bigint allocated_point_used
        bigint unit_price
        varchar product_name_snap
        enum status
    }
    payment {
        bigint id PK
        bigint order_id FK, UK
        int reconcile_attempt_count
        bigint amount
        bigint canceled_amount
        datetime confirming_at
        datetime expires_at
        datetime next_reconcile_at
        datetime paid_at
        varchar confirm_idempotency_key UK
        varchar fail_reason
        varchar payment_key UK
        varchar pg_order_id UK
        varchar prepare_idempotency_key
        enum gateway_type
        enum status
    }
    payment_cancel {
        bigint id PK
        bigint payment_id
        bit pg_cancel_completed
        bigint cancel_amount
        datetime canceled_at
        varchar idempotency_key
        varchar pg_cancellation_id UK
        varchar fail_reason
        varchar reason
        varchar cancel_finger_print UK
        varchar order_product_snapshot
        enum failure_phase
        enum status
    }
    product {
        bigint id PK
        bit is_active
        datetime deleted_at
        bigint price
        varchar description
        varchar name
    }
    inventory {
        bigint id PK
        bigint product_id FK, UK
        datetime deleted_at
        bigint reserved
        bigint stock
    }
    inventory_reservation {
        bigint id PK
        bigint inventory_id
        bigint order_id
        bigint product_id
        bigint qty
        enum release_reason
        enum status
    }
    users ||--o{ orders : "places"
    orders ||--o{ order_product : "contains"
    orders ||--o| payment : "paid by"
    payment ||..o{ payment_cancel : "cancels"
    payment_cancel |o--o{ order_product : "covers"
    product ||--o| inventory : "stock of"
    product ||..o{ order_product : "ordered"
    orders ||..o{ inventory_reservation : "reserves"
    inventory ||..o{ inventory_reservation : "reserved from"
```

## 회원·장바구니·포인트·쿠폰

```mermaid
erDiagram
    users {
        bigint id PK
        varchar name
        varchar email UK
    }
    address {
        bigint id PK
        bigint user_id FK
        bit is_default
        varchar zipcode
        varchar phone_number
        varchar receiver
        varchar address
        varchar memo
    }
    cart {
        bigint id PK
        bigint user_id FK
        bigint item_count
        bigint item_total_price
    }
    cart_item {
        bigint id PK
        bigint cart_id FK
        bigint product_id FK
        bigint qty
    }
    product {
        bigint id PK
        bit is_active
        datetime deleted_at
        bigint price
        varchar description
        varchar name
    }
    point {
        bigint id PK
        bigint user_id UK
        bigint balance
        bigint reserved
    }
    point_reservation {
        bigint id PK
        bigint order_id UK
        bigint user_id
        bigint amount
        enum release_reason
        enum status
    }
    point_history {
        bigint id PK
        bigint source_id
        bigint user_id
        bigint amount
        bigint balance_after_change
        enum change_type
        enum source_type
    }
    point_charge {
        bigint id PK
        bigint user_id
        tinyint status
        bigint amount
        bigint balance_after_change
        varchar fail_reason
        varchar idempotency_key
    }
    coupon {
        bigint id PK
        bit is_active
        bigint discount_value
        datetime end_at
        bigint issue_limit
        bigint issue_limit_per_user
        bigint issued_count
        bigint min_order_amount
        datetime start_at
        varchar code
        varchar name
        enum type
    }
    user_coupon {
        bigint id PK
        bigint coupon_id
        bigint order_id
        bigint user_id
        datetime issued_at
        datetime used_at
        enum status
    }
    orders {
        bigint id PK
        bigint user_id FK
        varchar shipping_zipcode
        bigint coupon_discount_total
        bigint item_total
        bigint payment_amount
        bigint point_used_total
        varchar shipping_phone
        varchar shipping_receiver
        varchar shipping_address
        varchar memo
        varchar order_session_id
        enum status
    }
    users ||--o{ address : "has"
    users |o--o{ cart : "has"
    cart ||--o{ cart_item : "contains"
    product ||--o{ cart_item : "added"
    users ||..o| point : "has"
    users ||..o{ point_history : "logs"
    users ||..o{ point_charge : "charges"
    users ||..o{ point_reservation : "reserves"
    orders ||..o| point_reservation : "uses point"
    users ||..o{ user_coupon : "owns"
    coupon ||..o{ user_coupon : "issued as"
    orders |o..o{ user_coupon : "used in"
```

## 이벤트·집계

```mermaid
erDiagram
    outbox_event {
        bigint id PK
        bigint aggregate_id
        int retry_count
        datetime next_retry_at
        enum aggregate_type
        enum event_type
        longtext last_error
        longtext payload
        enum status
    }
    daily_product_sales {
        bigint product_id PK
        date sales_date PK
        bigint sales_count
    }
    popular_product_snapshot {
        bigint snapshot_id PK
        longtext json
        enum range_type UK
    }
    product {
        bigint id PK
        bit is_active
        datetime deleted_at
        bigint price
        varchar description
        varchar name
    }
    orders {
        bigint id PK
        bigint user_id FK
        varchar shipping_zipcode
        bigint coupon_discount_total
        bigint item_total
        bigint payment_amount
        bigint point_used_total
        varchar shipping_phone
        varchar shipping_receiver
        varchar shipping_address
        varchar memo
        varchar order_session_id
        enum status
    }
    orders ||..o{ outbox_event : "aggregate (ORDER)"
    product ||..o{ daily_product_sales : "sold"
```

## 테이블 정의

### 회원·배송지

#### `users`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `name` | varchar(50) | X |  |  |
| `email` | varchar(100) | X | UK | 로그인 식별용 |

#### `address`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `is_default` | bit(1) | X |  | 기본 배송지 여부 |
| `zipcode` | varchar(5) | X |  | 우편번호 5자리 |
| `user_id` | bigint | X | FK → users.id |  |
| `phone_number` | varchar(20) | X |  |  |
| `receiver` | varchar(100) | X |  |  |
| `address` | varchar(200) | X |  |  |
| `memo` | varchar(255) | O |  |  |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

### 상품·재고

#### `product`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `is_active` | bit(1) | X |  |  |
| `deleted_at` | datetime(6) | O |  | 삭제 시각 |
| `price` | bigint | X |  | 원 단위 |
| `description` | varchar(1000) | X |  |  |
| `name` | varchar(255) | X |  |  |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `inventory`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `deleted_at` | datetime(6) | O |  |  |
| `product_id` | bigint | X | FK UK → product.id |  |
| `reserved` | bigint | X |  | 결제 준비로 잡아 둔 수량. 판매 가능 = stock - reserved |
| `stock` | bigint | X |  | 실제 재고 |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `inventory_reservation`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `inventory_id` | bigint | X | ⇢ inventory.id |  |
| `order_id` | bigint | X | ⇢ orders.id |  |
| `product_id` | bigint | X | ⇢ product.id |  |
| `qty` | bigint | X |  | 예약 수량 |
| `release_reason` | enum | O |  | 해제 사유: ADMIN_CANCELED, ORDER_CANCELED, ORDER_CHANGED, PAYMENT_CANCELED, PAYMENT_EXPIRED, PAYMENT_FAILED, PAYMENT_REPREPARED |
| `status` | enum | X |  | 예약 상태: CONFIRMED, RELEASED, RESERVED |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

- 유니크 `ux_inventory_reservation_order_inventory` (order_id, inventory_id)

### 장바구니

#### `cart`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `item_count` | bigint | X |  |  |
| `item_total_price` | bigint | X |  |  |
| `user_id` | bigint | O | FK → users.id |  |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `cart_item`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `cart_id` | bigint | X | FK → cart.id |  |
| `product_id` | bigint | X | FK → product.id |  |
| `qty` | bigint | X |  |  |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

- 유니크 `ux_cart_product_per_cart` (cart_id, product_id)

### 주문·결제

#### `orders`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `shipping_zipcode` | varchar(5) | X |  | 배송지 스냅샷 |
| `coupon_discount_total` | bigint | X |  | 쿠폰 할인 합계 |
| `item_total` | bigint | X |  | 상품 총액 |
| `payment_amount` | bigint | X |  | 결제 금액 |
| `point_used_total` | bigint | X |  | 사용 포인트 |
| `user_id` | bigint | X | FK → users.id |  |
| `shipping_phone` | varchar(20) | X |  | 배송지 스냅샷 |
| `shipping_receiver` | varchar(100) | X |  | 배송지 스냅샷 |
| `shipping_address` | varchar(200) | X |  | 배송지 스냅샷 |
| `memo` | varchar(255) | O |  |  |
| `order_session_id` | varchar(255) | X |  | 주문서 식별 키. 같은 사용자의 중복 생성 방지 |
| `status` | enum | X |  | 주문 상태: CANCELED, DRAFT, PAID, PARTIAL_CANCELED, PAYMENT_PENDING |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

- 인덱스 `ix_orders_created_at` (created_at)
- 유니크 `ux_userid_and_ordersessionid` (user_id, order_session_id)

#### `order_product`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `allocated_coupon_discount` | bigint | X |  | 상품에 배분한 쿠폰 할인 |
| `allocated_point_used` | bigint | X |  | 상품에 배분한 포인트 |
| `applied_coupon_id` | bigint | O | ⇢ coupon.id |  |
| `order_id` | bigint | X | FK → orders.id |  |
| `payment_cancel_id` | bigint | O | FK → payment_cancel.id | 이 상품을 취소한 취소 건 |
| `product_id` | bigint | X | ⇢ product.id |  |
| `unit_price` | bigint | X |  | 주문 당시 단가. 한 행이 상품 1개 |
| `product_name_snap` | varchar(255) | X |  | 주문 당시 상품명 |
| `status` | enum | X |  | CANCELED, ORDERED |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `payment`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `reconcile_attempt_count` | int | X |  | 복구 시도 횟수 |
| `amount` | bigint | X |  | PG에 요청하는 금액 |
| `canceled_amount` | bigint | X |  | 누적 취소 금액 |
| `confirming_at` | datetime(6) | O |  | 승인 시작 시각 |
| `expires_at` | datetime(6) | X |  | READY 유효 시각 |
| `next_reconcile_at` | datetime(6) | O |  | 다음 복구 가능 시각 |
| `order_id` | bigint | X | FK UK → orders.id | 주문당 결제 1행. 재결제 때 재사용 |
| `paid_at` | datetime(6) | O |  | 승인 시각 |
| `confirm_idempotency_key` | varchar(255) | O | UK | PG 승인 요청 멱등키 |
| `fail_reason` | varchar(255) | O |  |  |
| `payment_key` | varchar(255) | O | UK | PG가 발급한 결제 식별자 |
| `pg_order_id` | varchar(255) | X | UK | PG에 보내는 주문 번호. 결제 준비를 새로 할 때마다 발급 |
| `prepare_idempotency_key` | varchar(255) | X |  | 결제 준비 중복 요청 판별 |
| `gateway_type` | enum | X |  | KAKAO, TOSS |
| `status` | enum | X |  | CANCELLED, CONFIRMING, EXPIRED, FAILED, PARTIAL_CANCELED, READY, RESET, SUCCESS |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `payment_cancel`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `pg_cancel_completed` | bit(1) | X |  | PG 취소 완료 여부 |
| `cancel_amount` | bigint | X |  |  |
| `canceled_at` | datetime(6) | O |  |  |
| `payment_id` | bigint | X | ⇢ payment.id |  |
| `idempotency_key` | varchar(100) | X |  | 취소 요청 키 |
| `pg_cancellation_id` | varchar(100) | O | UK | PG 취소 거래 ID |
| `fail_reason` | varchar(500) | O |  |  |
| `reason` | varchar(500) | X |  |  |
| `cancel_finger_print` | varchar(255) | X | UK | 결제와 대상 상품 조합의 지문. 같은 취소 중복 방지 |
| `order_product_snapshot` | varchar(255) | X |  | 취소 대상 주문상품 ID 목록 |
| `failure_phase` | enum | X |  | PG 호출 전/후 실패 구분: AFTER_PG, BEFORE_PG |
| `status` | enum | X |  | FAILED_PERMANENT, FAILED_RETRYABLE, PROCESSING, REQUESTED, SUCCEEDED |

### 포인트

#### `point`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `balance` | bigint | X |  | 보유 포인트 |
| `reserved` | bigint | X |  | 결제 준비로 잡아 둔 포인트 |
| `user_id` | bigint | X | UK ⇢ users.id |  |

#### `point_reservation`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `amount` | bigint | X |  | 예약 포인트 |
| `order_id` | bigint | X | UK ⇢ orders.id |  |
| `user_id` | bigint | X | ⇢ users.id |  |
| `release_reason` | enum | O |  | ADMIN_CANCELED, ORDER_CANCELED, ORDER_CHANGED, PAYMENT_CANCELED, PAYMENT_EXPIRED, PAYMENT_FAILED, PAYMENT_REPREPARED |
| `status` | enum | X |  | CONFIRMED, RELEASED, RESERVED |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `point_history`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `amount` | bigint | O |  | 변동량 |
| `balance_after_change` | bigint | O |  | 변동 후 잔액 |
| `source_id` | bigint | O | ⇢ source_type에 따른 대상 |  |
| `user_id` | bigint | O | ⇢ users.id |  |
| `change_type` | enum | O |  | CANCEL, CHARGE, EARN, EXPIRE, USE |
| `source_type` | enum | O |  | ADMIN, CHARGE, EVENT, ORDER |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

- 유니크 `uk_user_sourceType_sourceId_change_type` (user_id, source_type, source_id, change_type)

#### `point_charge`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `status` | tinyint | O |  | enum 순번 저장: 0 PENDING, 1 SUCCEEDED, 2 FAILED |
| `amount` | bigint | O |  |  |
| `balance_after_change` | bigint | O |  |  |
| `user_id` | bigint | O | ⇢ users.id |  |
| `fail_reason` | varchar(255) | O |  |  |
| `idempotency_key` | varchar(255) | O |  | 충전 중복 방지 |

- 유니크 `uk_point_charge_user_id_idempotency_key` (user_id, idempotency_key)

### 쿠폰

#### `coupon`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `is_active` | bit(1) | O |  |  |
| `discount_value` | bigint | O |  |  |
| `end_at` | datetime(6) | O |  |  |
| `issue_limit` | bigint | O |  | 총 발급 한도 |
| `issue_limit_per_user` | bigint | O |  | 사용자당 한도 |
| `issued_count` | bigint | O |  | 발급 수 |
| `min_order_amount` | bigint | O |  |  |
| `start_at` | datetime(6) | O |  |  |
| `code` | varchar(255) | O |  |  |
| `name` | varchar(255) | O |  |  |
| `type` | enum | O |  | FIXED, PERCENT |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `user_coupon`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `coupon_id` | bigint | O | ⇢ coupon.id |  |
| `issued_at` | datetime(6) | O |  |  |
| `order_id` | bigint | O | ⇢ orders.id |  |
| `used_at` | datetime(6) | O |  |  |
| `user_id` | bigint | O | ⇢ users.id |  |
| `status` | enum | O |  | EXPIRED, ISSUED, USED |

- 유니크 `ux_couponId_and_userId` (user_id, coupon_id)

### 이벤트·집계

#### `outbox_event`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `id` | bigint | X | PK |  |
| `retry_count` | int | X |  | 재시도 횟수 |
| `aggregate_id` | bigint | O | ⇢ aggregate_type에 따른 대상 |  |
| `next_retry_at` | datetime(6) | O |  | 다음 처리 시각 |
| `aggregate_type` | enum | O |  | ORDER, POINT_CHARGE |
| `event_type` | enum | O |  | ORDER_PAID_POPULAR_INCREMENT, PAYMENT_COMPLETION_GIVE_POINT, POINT_CHARGED |
| `last_error` | longtext | O |  | 마지막 오류 |
| `payload` | longtext | O |  | 이벤트 JSON |
| `status` | enum | O |  | 처리 상태: DONE, FAILED, PENDING, PROCESSED |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

- 인덱스 `ix_outbox_status_nextRetry_id` (status, next_retry_at, id)
- 유니크 `ux_outbox_agg_event` (aggregate_id, aggregate_type, event_type)

#### `daily_product_sales`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `sales_date` | date | X | PK |  |
| `product_id` | bigint | X | PK ⇢ product.id |  |
| `sales_count` | bigint | O |  | 해당 일자 판매 수 |
| `created_at` | datetime(6) | O |  |  |
| `updated_at` | datetime(6) | O |  |  |

#### `popular_product_snapshot`

| 컬럼 | 타입 | NULL | 키·참조 | 설명 |
|---|---|---|---|---|
| `snapshot_id` | bigint | X | PK |  |
| `json` | longtext | X |  | 인기 상품 목록 JSON |
| `range_type` | enum | X | UK | 집계 기간(일): SEVEN 7, THIRTY 30, TEST 71 |
| `created_at` | datetime(6) | X |  |  |

## 상태 값 참고

| 항목 | 설명 |
|---|---|
| `orders.status` | DRAFT → PAYMENT_PENDING → PAID → PARTIAL_CANCELED / CANCELED. 결제 실패·만료 시 DRAFT로 복귀 |
| `payment.status` | 전이는 [상태 전이 문서](order-payment/state-transition.md) 참고 |
| `outbox_event.status` | PENDING → PROCESSED, 실패 시 FAILED. `DONE`은 정의만 있고 설정하는 코드가 없음 |

## 설계 메모

- `payment`는 주문과 1:1입니다. 재결제하면 같은 행을 다시 `READY`로 만들고 `pg_order_id`를 새로 발급합니다.
- 재고와 포인트는 `reserved` 컬럼과 예약 테이블로 결제 준비와 확정을 나눕니다.
- 주문의 배송지와 상품명·단가는 스냅샷이라 원본이 바뀌어도 유지됩니다.
- `inventory`는 상품당 1행입니다(`product_id` 유니크).

## 코드상 확인된 한계

| 항목 | 내용 |
|---|---|
| 복구 조회 인덱스 | `payment(status, next_reconcile_at, id)` 인덱스는 리포지토리 주석에만 있고 스키마에 생성되지 않음 |
| 사용자당 쿠폰 수 | `user_coupon(user_id, coupon_id)` 유니크 때문에 `issue_limit_per_user`가 2 이상이어도 1장만 저장 가능 |
| 쿠폰 코드 | `coupon.code`에 유니크 제약이 없음 |
| 충전 상태 | `point_charge.status`가 순번으로 저장되어 enum 순서를 바꾸면 기존 데이터 의미가 달라짐 |
| ID 생성 | `inventory`만 `GenerationType.AUTO`라 `inventory_seq` 테이블을 사용 |
| 장바구니 | `cart.user_id`는 NULL을 허용하고 유니크가 아님 |
