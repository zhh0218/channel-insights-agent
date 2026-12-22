SELECT order_day, order_id, line_no, product, units, amount FROM v_sales
WHERE dealer = :dealer AND currency = :currency AND channel IN (:channels)
  AND (order_day BETWEEN :prior AND :priorEnd OR order_day BETWEEN :start AND :finish)
ORDER BY order_day, order_id, line_no
