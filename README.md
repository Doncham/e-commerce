# 🛍️ Server — E-Commerce Backend

## 프로젝트 개요
Spring Boot로 만든 이커머스 백엔드입니다. 선착순 쿠폰의 초과·중복 발급 방지, 응답이 불확실한 PG 결제의 확정,
아웃박스 기반 후속 처리처럼 **동시성과 장애 상황의 정합성**을 중점적으로 다룹니다.

## 🗂️ 문서
- [API 명세서](https://github.com/Doncham/e-commerce/blob/readme/docs/openapi.yaml)
- [ERD](https://github.com/Doncham/e-commerce/blob/readme/docs/erd.md)
- [인프라 구성도](https://github.com/Doncham/e-commerce/blob/readme/docs/infra.md)
- [선착순 쿠폰](docs/coupon/README.md) — Redis Lua 접수 + 워커 복구 설계

---

## 주요 시나리오
1️⃣ 사용자는 상품을 조회하고 장바구니에 담는다.
2️⃣ 장바구니를 기반으로 주문 초안을 생성한다.
3️⃣ 쿠폰을 적용하거나 해제한다.
4️⃣ 결제 요청 시 Idempotency-Key 를 통해 중복 결제를 방지한다.
5️⃣ 결제 승인 요청을 PG(Toss)에 보내고, 응답이 불확실하면 스케줄러가 PG에 결과를 조회해 확정한다.
6️⃣ 결제가 승인되면 재고와 쿠폰이 커밋되어 주문이 확정된다.

---

## ⚙ 기술 스택
| 구분        | 사용 기술                                  |
| --------- | -------------------------------------- |
| Language  | Java 17                                |
| Framework | Spring Boot 3, Spring Security, JPA    |
| DB        | MySQL (RDS)                            |
| Cache     | Redis (인기상품 캐시·랭킹, 선착순 쿠폰 접수), Caffeine |
| 비동기       | DB 아웃박스 + 스케줄러 (포인트 적립 등 후속 처리)          |
| PG        | Toss Payments                          |
| Infra     | Docker Compose (MySQL 읽기/쓰기 분리, Redis, Prometheus, Grafana) |
| Docs      | OpenAPI 3.0, Mermaid ERD (초기 설계 기준)    |

---

## 🚀 API 요약
구현된 엔드포인트만 정리했습니다. (`docs/openapi.yaml`은 초기 설계 기준이라 아래와 다릅니다.)

| 기능             | 경로                                           | 설명                        |
| -------------- | -------------------------------------------- | ------------------------- |
| 주문서 생성/수정      | `PUT /api/v1/order/create`                   | 장바구니 항목으로 주문 초안 생성·갱신     |
| 결제 승인          | `POST /api/v1/payment`                       | PG 승인 요청 (confirm 멱등성 키 사용) |
| 결제 조회          | `GET /api/v1/payment/{paymentId}`            | 결제 상세                     |
| 포인트 충전         | `POST /api/v1/points/charge`                 | 멱등성 키로 중복 충전 방지           |
| 쿠폰 발급          | `POST /api/v1/coupon/issue`                  | 일반 쿠폰 발급 (분산 락)           |
| 인기 상품 조회       | `GET /api/v1/product/popular`                | 기간별 인기 상품 (Redis 캐시)      |
| 선착순 쿠폰 접수      | `POST /api/v1/first-come-coupons/apply`      | Redis Lua로 수량·중복·종료 판단   |
| 선착순 쿠폰 시작(내부)  | `POST /api/v1/first-come-coupons/{id}/start` | `X-Internal-Token` 필요     |

인증(JWT)과 회원가입·로그인, 장바구니·상품 목록 API는 아직 구현되지 않았습니다.

---
## 🧪 테스트 전략
단위 테스트 : JUnit + Mockito 로 도메인 단위 검증
통합 테스트 : MySQL은 Testcontainers, Redis는 로컬 인스턴스(127.0.0.1:6379)에 연결해 실환경 테스트
시나리오 테스트 : 주문→결제 승인→재고·포인트 확정까지 검증, 선착순 쿠폰은 시작→접수→복구→정리 흐름 검증

---
## ✅ 핵심 설계 포인트
| 항목     | 설명                             |
| ------ | ------------------------------ |
| 동시성 제어 | 재고·포인트·주문은 DB 비관적 락, 일반 쿠폰 발급은 Redisson 락, 선착순 쿠폰은 Redis Lua |
| 멱등성 보장 | 결제/주문 요청에 Idempotency-Key 적용   |
| 일관성    | 결제 완료 시점에 재고, 쿠폰, 주문 상태 동기화    |
| 장애 복원성 | 아웃박스 재시도(지수 백오프, 최종 FAILED), 결제 reconcile 스케줄러, 선착순 쿠폰 워커 복구 |


