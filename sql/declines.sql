-- 核算 2013 年第三季度与 2012 年第三季度的经销商销售额
-- 数据源为微软 AdventureWorksDW 仓库的 CSV 版本，按订单日期选取美元订单。
-- https://github.com/microsoft/sql-server-samples/tree/b47eadc85277f72843647223cde53aa1b85ffcb8/samples/databases/adventure-works/data-warehouse-install-script
-- 在包含 dbo.FactResellerSales、dbo.DimReseller、dbo.DimCurrency 的库运行。
-- 如需查单个经销商，把最后的 SELECT 改为 SELECT * FROM reseller ORDER BY ResellerKey。
WITH reseller AS (
    SELECT f.ResellerKey, r.BusinessType,
           SUM(CASE WHEN f.OrderDateKey < 20130101 THEN 1 ELSE 0 END) AS rows_py,
           SUM(CASE WHEN f.OrderDateKey >= 20130101 THEN 1 ELSE 0 END) AS rows_cy,
           SUM(CASE WHEN f.OrderDateKey < 20130101 THEN CAST(f.SalesAmount AS DECIMAL(20,4)) ELSE 0 END) AS amt_py,
           SUM(CASE WHEN f.OrderDateKey >= 20130101 THEN CAST(f.SalesAmount AS DECIMAL(20,4)) ELSE 0 END) AS amt_cy
    FROM dbo.FactResellerSales AS f
    JOIN dbo.DimReseller AS r ON r.ResellerKey = f.ResellerKey
    JOIN dbo.DimCurrency AS c ON c.CurrencyKey = f.CurrencyKey
    WHERE c.CurrencyAlternateKey = 'USD'
      AND (f.OrderDateKey BETWEEN 20120701 AND 20120930
        OR f.OrderDateKey BETWEEN 20130701 AND 20130930)
    GROUP BY f.ResellerKey, r.BusinessType
)
SELECT BusinessType,ResellerKey,amt_py-amt_cy AS decline, amt_py, amt_cy
FROM reseller WHERE rows_py>0 AND rows_cy>0 AND amt_py>amt_cy
ORDER BY decline DESC, ResellerKey;
