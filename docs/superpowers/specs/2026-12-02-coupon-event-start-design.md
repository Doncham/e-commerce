# 선착순 쿠폰 이벤트 시작 (설계, 승인됨: A안)

## 의도
워커가 복구 대상 쿠폰을 찾지 못하고, 운영 코드가 수량 키를 만들지 않아 "시작 → 접수 → 복구" 흐름이 끊겨 있다.

## 접근
- A. 이벤트 시작 API가 등록과 수량 설정을 담당 (선택): 빠진 두 연결을 함께 해결. API와 관리자 호출이 필요.
- B. 접수 Lua에서 등록: 변경은 작지만 수량 설정이 남음.
- C. startAt 기준 자동 시작: 다중 인스턴스, 놓친 시작 처리까지 필요해 범위 초과.

## 설계
- POST /api/v1/first-come-coupons/{couponId}/start → 204
- 인증: X-Internal-Token == app.internal.token. 설정이 비어 있으면 모두 거절. 실패 401.
- 시작 조건: 쿠폰 존재(없으면 404), isActive, startAt <= now <= endAt, issueLimit >= 1 (불충족 409).
- 순서: coupon:event:keys 등록 후 coupon:{id}:quantity = issueLimit. 접수가 열린 쿠폰은 항상 복구 대상이 된다.
- 재호출 가능. 신청 ZSET은 건드리지 않는다.
- ActiveCouponRegistry를 infrastructure/persistence/redis로 옮겨 등록·조회를 담당. 키는 coupon:event:keys, TTL 없음.
- 구현자 판단: startAt/endAt은 KST로 해석.

## 제외
이벤트 종료·목록 제거, 접수 시 기간 검사, 기존 DbPoolAdminController 변경.
