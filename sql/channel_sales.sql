-- Optional isolated dataset for a separate DataAgent installation.
-- Load the CSV created by eval/export_dataagent.py, skipping its header.
-- Use the same authorized channel as the Java instance.
CREATE TABLE channel_sales (
    dealer INTEGER NOT NULL,
    channel VARCHAR(12) NOT NULL,
    order_day INTEGER NOT NULL,
    currency CHAR(3) NOT NULL,
    amount DECIMAL(20,4) NOT NULL
);
CREATE INDEX channel_sales_lookup ON channel_sales (currency, channel, order_day, dealer);
