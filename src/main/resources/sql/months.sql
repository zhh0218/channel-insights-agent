WITH matched AS (
    SELECT dealer, order_day, amount,
           (:firstMonth + MOD(FLOOR(MOD(order_day, 10000) / 100) - 1, 3)) AS month_no,
           MIN(order_day) OVER (PARTITION BY dealer) AS first_day,
           MAX(order_day) OVER (PARTITION BY dealer) AS last_day
    FROM v_sales
    WHERE currency = :currency AND channel IN (:channels)
      AND (order_day BETWEEN :prior AND :priorEnd OR order_day BETWEEN :start AND :finish)
)
SELECT month_no,
       SUM(CASE WHEN order_day < :start THEN amount ELSE 0 END) AS old_amount,
       SUM(CASE WHEN order_day >= :start THEN amount ELSE 0 END) AS new_amount,
       SUM(CASE WHEN order_day < :start AND last_day >= :start THEN amount ELSE 0 END) AS old_common,
       SUM(CASE WHEN order_day >= :start AND first_day < :start THEN amount ELSE 0 END) AS new_common
FROM matched GROUP BY month_no
