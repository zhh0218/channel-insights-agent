SELECT * FROM (
SELECT dealer, channel, dealer_name,
       COUNT(*) AS lines,
       COUNT(DISTINCT CASE WHEN order_day < :start THEN order_id END) AS old_orders,
       COUNT(DISTINCT CASE WHEN order_day >= :start THEN order_id END) AS new_orders,
       SUM(CASE WHEN order_day < :start THEN amount ELSE 0 END) AS old_amount,
       SUM(CASE WHEN order_day >= :start THEN amount ELSE 0 END) AS new_amount
FROM v_sales
WHERE currency = :currency AND channel IN (:channels)
  AND (order_day BETWEEN :prior AND :priorEnd OR order_day BETWEEN :start AND :finish)
GROUP BY dealer, channel, dealer_name
) amounts
ORDER BY old_amount - new_amount DESC, dealer
