package reberu;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class LockWaits {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static final Duration POLL = Duration.ofMillis(200);

    private LockWaits() {
    }

    public static void await(DataSource dataSource, int waiters, Future<?> blocked, String label)
            throws InterruptedException {
        String sql = waitersSql(dataSource);
        JdbcClient jdbc = JdbcClient.create(dataSource);
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        int seen = 0;
        while (System.nanoTime() < deadline) {
            if (blocked.isDone()) {
                throw new AssertionError(label + ": 잠금을 기다리지 않고 끝남");
            }
            seen = jdbc.sql(sql).query(Integer.class).single();
            if (seen >= waiters) {
                return;
            }
            Thread.sleep(POLL.toMillis());
        }
        throw new AssertionError(label + ": 잠금 대기 " + waiters + "개를 기다렸으나 " + seen + "개");
    }

    private static String waitersSql(DataSource dataSource) {
        String product;
        try (Connection connection = dataSource.getConnection()) {
            product = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT);
        }
        catch (SQLException failed) {
            throw new IllegalStateException(failed);
        }
        if (product.contains("postgresql")) {
            return "SELECT COUNT(DISTINCT pid) FROM pg_locks WHERE NOT granted AND pid <> pg_backend_pid()";
        }
        if (product.contains("mariadb")) {
            return "SELECT COUNT(*) FROM information_schema.INNODB_TRX WHERE trx_state = 'LOCK WAIT'";
        }
        if (product.contains("mysql")) {
            return "SELECT COUNT(DISTINCT REQUESTING_ENGINE_TRANSACTION_ID) FROM performance_schema.data_lock_waits";
        }
        throw new IllegalStateException("잠금 대기를 확인할 수 없는 DB: " + product);
    }

}
