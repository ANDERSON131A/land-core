package io.github.anderson131a.landcore.sqlite;

import io.github.anderson131a.landcore.api.SpaceId;
import io.github.anderson131a.landcore.api.ActorId;
import io.github.anderson131a.landcore.core.PaymentReview;
import io.github.anderson131a.landcore.core.IdSource;
import io.github.anderson131a.landcore.core.PurchaseStore;
import io.github.anderson131a.landcore.core.PurchaseEngine.Event;
import java.nio.file.Path;
import java.sql.*;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Consumer;

/** One SQLite connection per adapter. Pass the same instance as store and ID source. */
public final class SqliteStore implements PurchaseStore, IdSource, PaymentReview, AutoCloseable {
    private final Connection db;
    private boolean writing;
    private long dataVersion;
    private SpaceId cachedSpace;
    private World cachedWorld;

    public SqliteStore(Path file) {
        try {
            db = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot open " + file, e);
        }
        try {
            transaction(() -> {
                try (var s = db.createStatement()) {
                    int version;
                    try (var rs = s.executeQuery("PRAGMA user_version")) {
                        rs.next();
                        version = rs.getInt(1);
                    }
                    if (version == 0) {
                        s.executeUpdate("""
                            CREATE TABLE worlds(space TEXT PRIMARY KEY NOT NULL,
                              revision INTEGER NOT NULL CHECK(revision>=0), snapshot BLOB NOT NULL) STRICT
                            """);
                        s.executeUpdate("""
                            CREATE TABLE sequences(kind TEXT PRIMARY KEY NOT NULL,
                              value INTEGER NOT NULL CHECK(value>0)) STRICT
                            """);
                        version = 1;
                    }
                    if (version == 1) {
                        s.executeUpdate("""
                            CREATE TABLE delivery(space TEXT NOT NULL, subscriber TEXT NOT NULL,
                              acknowledged INTEGER NOT NULL CHECK(acknowledged>=0),
                              PRIMARY KEY(space,subscriber)) STRICT
                            """);
                        version = 2;
                    }
                    if (version == 2) {
                        s.executeUpdate("""
                            CREATE TABLE payments(space TEXT NOT NULL, actor TEXT NOT NULL, invoice TEXT NOT NULL,
                              reference TEXT NOT NULL UNIQUE, amount INTEGER NOT NULL CHECK(amount>0),
                              status TEXT NOT NULL, reviewer TEXT, evidence TEXT,
                              PRIMARY KEY(space,actor,invoice),
                              CHECK((status='PAYMENT_UNKNOWN' AND reviewer IS NULL AND evidence IS NULL)
                                OR (status IN ('PAID','NOT_CHARGED') AND reviewer IS NOT NULL AND evidence IS NOT NULL)))
                              STRICT
                            """);
                        s.execute("PRAGMA user_version=3");
                    } else if (version != 3) throw new SQLException("Unsupported schema: " + version);
                }
                return null;
            });
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    @FunctionalInterface
    private interface Work<T> { T run() throws SQLException; }

    private <T> T transaction(Work<T> body) {
        if (writing) throw new IllegalStateException("Nested world transaction");
        try (var s = db.createStatement()) {
            s.execute("BEGIN IMMEDIATE");
            writing = true;
            try {
                T result = body.run();
                s.execute("COMMIT");
                return result;
            } catch (SQLException | RuntimeException | Error e) {
                try { s.execute("ROLLBACK"); }
                catch (SQLException rollback) { e.addSuppressed(rollback); }
                throw e;
            } finally {
                writing = false;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("SQLite transaction failed", e);
        }
    }

    @Override public synchronized World read(SpaceId space) {
        // data_version changes on commits from other connections. Local writes
        // invalidate explicitly, even when only a request receipt changed.
        try (var statement = db.createStatement(); var row = statement.executeQuery("PRAGMA data_version")) {
            row.next();
            long current = row.getLong(1);
            if (current == dataVersion && space.equals(cachedSpace)) return cachedWorld;
            dataVersion = current;
            cachedSpace = null;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot check database revision", e);
        }
        try (var q = db.prepareStatement("SELECT revision,snapshot FROM worlds WHERE space=?")) {
            q.setString(1, space.value());
            try (var rs = q.executeQuery()) {
                if (!rs.next()) return World.empty();
                var world = WorldCodec.decode(rs.getBytes(2));
                if (world.revision() != rs.getLong(1)) throw new SQLException("Snapshot revision mismatch");
                cachedWorld = world;
                cachedSpace = space;
                return world;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot load " + space, e);
        }
    }

    @Override public synchronized <T> T transact(SpaceId space, Function<World, Change<T>> operation) {
        Change<T> committed = transaction(() -> {
            var before = read(space);
            var change = operation.apply(before);
            var after = Objects.requireNonNull(change.next());
            if (after != before) {
                try (var s = db.prepareStatement("""
                        INSERT INTO worlds(space,revision,snapshot) VALUES(?,?,?)
                        ON CONFLICT(space) DO UPDATE SET revision=excluded.revision,snapshot=excluded.snapshot
                        """)) {
                    s.setString(1, space.value());
                    s.setLong(2, after.revision());
                    s.setBytes(3, WorldCodec.encode(after));
                    s.executeUpdate();
                    cachedSpace = null;
                }
            }
            return change;
        });
        // Only publish after COMMIT. An intervening writer on another connection
        // changes data_version and invalidates this snapshot on the next read.
        cachedSpace = space;
        cachedWorld = committed.next();
        return committed.result();
    }

    @Override public synchronized String next(String kind) {
        if (kind.isEmpty()) throw new IllegalArgumentException("empty kind");
        try (var s = db.prepareStatement("""
                INSERT INTO sequences(kind,value) VALUES(?,1)
                ON CONFLICT(kind) DO UPDATE SET value=value+1 RETURNING value
                """)) {
            s.setString(1, kind);
            try (var rows = s.executeQuery()) {
                if (!rows.next()) throw new SQLException("Missing sequence");
                return kind + "-" + String.format(Locale.ROOT, "%08d", rows.getLong(1));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot allocate " + kind, e);
        }
    }

    /**
     * Trusted subscribers only. One worker per subscription; delivery is at least once.
     * A crash before page acknowledgement can repeat up to one page of events, so
     * recipients must deduplicate by eventId. No database lock is held during delivery.
     */
    public int deliver(SpaceId space, String subscriber, int limit, Consumer<Event> sink) {
        if (subscriber.isBlank() || limit < 1) throw new IllegalArgumentException("Invalid subscription");
        Objects.requireNonNull(sink);
        long cursor;
        synchronized (this) {
            if (writing) throw new IllegalStateException("Cannot publish during transaction");
            try (var query = db.prepareStatement("SELECT acknowledged FROM delivery WHERE space=? AND subscriber=?")) {
                query.setString(1, space.value());
                query.setString(2, subscriber);
                try (var rs = query.executeQuery()) {
                    cursor = rs.next() ? rs.getLong(1) : 0;
                }
            } catch (SQLException e) {
                throw new IllegalStateException("Cannot read subscriber cursor", e);
            }
        }
        int count = 0;
        var page = readEvents(space, cursor, limit);
        if (page.snapshotRequired()) throw new IllegalStateException("Subscriber requires a fresh snapshot");
        try {
            for (var event : page.events()) {
                sink.accept(event);
                count++;
            }
        } catch (RuntimeException | Error failure) {
            if (count > 0) {
                try { acknowledge(space, subscriber, page.events().get(count - 1)); }
                catch (RuntimeException ackFailure) { failure.addSuppressed(ackFailure); }
            }
            throw failure;
        }
        if (count > 0) acknowledge(space, subscriber, page.events().getLast());
        return count;
    }

    private synchronized void acknowledge(SpaceId space, String subscriber, Event event) {
        try (var ack = db.prepareStatement("""
                INSERT INTO delivery VALUES(?,?,?) ON CONFLICT(space,subscriber)
                DO UPDATE SET acknowledged=max(acknowledged,excluded.acknowledged)
                """)) {
            ack.setString(1, space.value());
            ack.setString(2, subscriber);
            ack.setLong(3, event.sequence());
            ack.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot acknowledge event " + event.eventId(), e);
        }
    }

    private static void bindInvoice(PreparedStatement s, PaymentReview.Key key) throws SQLException {
        s.setString(1, key.space().value());
        s.setString(2, key.actor().value());
        s.setString(3, key.invoice());
    }

    private static Entry entry(ResultSet row) throws SQLException {
        var key = new PaymentReview.Key(new SpaceId(row.getString("space")),
                new ActorId(row.getString("actor")), row.getString("invoice"));
        return new Entry(key, row.getString("reference"), row.getLong("amount"),
                Status.valueOf(row.getString("status")), row.getString("reviewer"), row.getString("evidence"));
    }

    private Entry findPayment(PaymentReview.Key key) throws SQLException {
        try (var s = db.prepareStatement("SELECT * FROM payments WHERE space=? AND actor=? AND invoice=?")) {
            bindInvoice(s, key);
            try (var rows = s.executeQuery()) { return rows.next() ? entry(rows) : null; }
        }
    }

    @Override public synchronized Attempt beginPayment(PaymentReview.Key key, String reference, long amount) {
        var pending = new Entry(key, reference, amount, Status.PAYMENT_UNKNOWN, null, null);
        return transaction(() -> {
            var prior = findPayment(key);
            if (prior != null) {
                if (prior.amount() != amount) throw new IllegalArgumentException("Invoice amount changed");
                return new Attempt(false, prior);
            }
            try (var s = db.prepareStatement("""
                    INSERT INTO payments(space,actor,invoice,reference,amount,status)
                    VALUES(?,?,?,?,?,'PAYMENT_UNKNOWN')
                    """)) {
                bindInvoice(s, key);
                s.setString(4, reference);
                s.setLong(5, amount);
                s.executeUpdate();
            }
            return new Attempt(true, pending);
        });
    }

    @Override public synchronized List<Entry> pendingPayments(SpaceId space) {
        try (var s = db.prepareStatement("""
                SELECT * FROM payments WHERE space=? AND status='PAYMENT_UNKNOWN' ORDER BY actor,invoice
                """)) {
            s.setString(1, space.value());
            var result = new ArrayList<Entry>();
            try (var rows = s.executeQuery()) {
                while (rows.next()) result.add(entry(rows));
            }
            return List.copyOf(result);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot read payment queue", e);
        }
    }

    @Override public synchronized Entry resolvePayment(PaymentReview.Key key, String reference,
                                                       Status status, String reviewer, String evidence) {
        if (status == Status.PAYMENT_UNKNOWN) throw new IllegalArgumentException("Missing decision");
        return transaction(() -> {
            var prior = findPayment(key);
            if (prior == null || !prior.reference().equals(reference))
                throw new IllegalArgumentException("Unknown invoice or reference");
            var resolved = new Entry(key, reference, prior.amount(), status, reviewer, evidence);
            if (resolved.equals(prior)) return prior;
            if (prior.status() != Status.PAYMENT_UNKNOWN) throw new IllegalStateException("Already resolved");
            try (var s = db.prepareStatement("""
                    UPDATE payments SET status=?,reviewer=?,evidence=? WHERE reference=? AND status='PAYMENT_UNKNOWN'
                    """)) {
                s.setString(1, status.name());
                s.setString(2, reviewer);
                s.setString(3, evidence);
                s.setString(4, reference);
                if (s.executeUpdate() != 1) throw new SQLException("Payment no longer pending");
            }
            return resolved;
        });
    }

    /** Online, consistent SQLite backup. The target must be a new file. */
    public synchronized void backup(Path target) {
        if (writing || java.nio.file.Files.exists(target)) throw new IllegalStateException("Backup requires a new file outside a transaction");
        try (var s = db.prepareStatement("VACUUM INTO ?")) {
            s.setString(1, target.toAbsolutePath().toString());
            s.execute();
        } catch (SQLException e) {
            throw new IllegalStateException("Backup failed: " + target, e);
        }
    }

    @Override public synchronized void close() {
        try { db.close(); }
        catch (SQLException e) { throw new IllegalStateException("Cannot close SQLite", e); }
    }
}
