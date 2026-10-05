-- 애플리케이션의 일별 인기 상품 원천 집계와 같은 형태의 쿼리이다.
-- 실제 실행 시간과 실행 계획을 함께 출력한다(MySQL 8.0.18+).
EXPLAIN ANALYZE
SELECT op.product_id, COUNT(op.product_id) AS sales_count
FROM order_product op
         JOIN orders o ON op.order_id = o.id
         JOIN payment p ON o.id = p.order_id
WHERE p.paid_at >= NOW() - INTERVAL 30 DAY
  AND p.paid_at < NOW() + INTERVAL 1 DAY
GROUP BY op.product_id
ORDER BY sales_count DESC, op.product_id ASC
    LIMIT 50;