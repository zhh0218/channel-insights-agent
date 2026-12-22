package io.channel;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.sql.*;
import java.util.HexFormat;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

/** Separate, ephemeral database. The application reader has SELECT on one view only. */
@Component
class SalesView implements AutoCloseable {
    static final String TSV_SHA256 = "ca524ede982b7d6a0fa20570f10a6f63f978caa7b4c0f074315ae49ab1ef0296";
    private final DriverManagerDataSource reader;
    private final Connection anchor;

    SalesView() throws Exception {
        String url = "jdbc:h2:mem:sales_" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        try (var db = DriverManager.getConnection(url, "loader", UUID.randomUUID().toString());
             var ddl = db.createStatement()) {
            ddl.execute("""
                CREATE TABLE sales (
                    dealer INT, channel VARCHAR(12), dealer_name VARCHAR(180), order_day INT,
                    currency CHAR(3), order_id VARCHAR(32), line_no INT, product INT, units INT,
                    amount DECIMAL(20,4), PRIMARY KEY (order_id, line_no))
                """);
            load(db);
            ddl.execute("CREATE INDEX orders_idx ON sales(currency,order_day,channel,dealer)");
            ddl.execute("CREATE VIEW v_sales AS SELECT * FROM sales");
            ddl.execute("CREATE USER analyst PASSWORD '" + password + "'");
            ddl.execute("GRANT SELECT ON v_sales TO analyst");
            reader = new DriverManagerDataSource(url, "analyst", password);
            anchor = reader.getConnection();
        }
    }

    private void load(Connection db) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        var resource = new ClassPathResource("sample/sales.tsv.gz");
        try (var stream = new DigestInputStream(new GZIPInputStream(resource.getInputStream()), digest);
             var file = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
             var insert = db.prepareStatement("INSERT INTO sales VALUES(?,?,?,?,?,?,?,?,?,?)")) {
            db.setAutoCommit(false);
            String row;
            int count = 0;
            while ((row = file.readLine()) != null) {
                String[] fields = row.split("\\t", -1);
                if (fields.length != 10) throw new IOException("Invalid sample row");
                for (int i = 0; i < 9; i++) insert.setString(i + 1, fields[i]);
                insert.setBigDecimal(10, new BigDecimal(fields[9]));
                insert.addBatch();
                if (++count % 2000 == 0) insert.executeBatch();
            }
            insert.executeBatch();
            if (count != 60855 || !TSV_SHA256.equals(HexFormat.of().formatHex(digest.digest()))) {
                throw new IOException("Sales sample is incomplete or modified");
            }
            db.commit();
            db.setAutoCommit(true);
        }
    }

    NamedParameterJdbcTemplate jdbc() { return new NamedParameterJdbcTemplate(reader); }
    public void close() throws SQLException { anchor.close(); }
}
