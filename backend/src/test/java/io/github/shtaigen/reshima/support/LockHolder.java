package io.github.shtaigen.reshima.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;

/**
 * A transaction on its own JDBC connection that takes a conflicting lock for the deterministic lock tests
 * ({@link DataApiTest#awaitBlockedBy}). {@code lock_timeout} 15 s, so a broken test fails instead of hanging.
 * Rolled back (unless committed) and closed by {@link #close()}.
 */
public final class LockHolder implements AutoCloseable {

    private final Connection connection;
    private final int pid;
    private boolean ended;

    public LockHolder(DataSource dataSource) throws SQLException {
        connection = dataSource.getConnection();
        boolean ok = false;
        try {
            connection.setAutoCommit(false);
            execute("set local lock_timeout = '15s'");
            try (PreparedStatement statement = connection.prepareStatement("select pg_backend_pid()");
                 ResultSet rs = statement.executeQuery()) {
                rs.next();
                pid = rs.getInt(1);
            }
            ok = true;
        } finally {
            if (!ok) {
                connection.rollback();
                connection.close();
            }
        }
    }

    /** The holder's backend process id, for {@code pg_blocking_pids}. */
    public int pid() {
        return pid;
    }

    public void execute(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.execute();
        }
    }

    /** The first column of the first row as text, read inside the holder's transaction. */
    public String queryString(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    public boolean isOpen() {
        return !ended;
    }

    public void commit() throws SQLException {
        ended = true;
        connection.commit();
    }

    public void rollback() throws SQLException {
        ended = true;
        connection.rollback();
    }

    @Override
    public void close() throws SQLException {
        try {
            if (!ended) {
                connection.rollback();
            }
        } finally {
            connection.close();
        }
    }
}
