package io.github.anderson131a.landcore.sqlite;

import io.github.anderson131a.landcore.api.*;
import io.github.anderson131a.landcore.memory.*;
import io.github.anderson131a.landcore.core.Reconciliation;
import io.github.anderson131a.landcore.core.PaymentReview.*;
import java.util.Map;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static io.github.anderson131a.landcore.sqlite.StoreContract.*;
import static org.junit.jupiter.api.Assertions.*;

class SqliteStoreTest {
    @TempDir Path dir;

    @Test void auditDetectsOffsettingDiscrepanciesDespiteBalancedTotal() {
        try (var db = new SqliteStore(dir.resolve("audit.db"))) {
            new StoreContract(db, db, T0).begin();
            Map<ActorId, Long> opening = Map.of(ME, 5000L, RIVAL, 5000L, OWNER, 5000L);
            var pending = Reconciliation.audit(db.read(SPACE), opening);
            assertTrue(pending.balanced());
            assertEquals(318, pending.held());
            assertEquals(906, pending.treasury());
            new StoreContract(db, db, T0.plus(Duration.ofDays(2))).bid();
            assertTrue(Reconciliation.audit(db.read(SPACE), opening).balanced());
            new StoreContract(db, db, T0.plus(Duration.ofDays(3))).advance();
            var finalReport = Reconciliation.audit(db.read(SPACE), opening);
            assertTrue(finalReport.balanced());
            assertEquals(0, finalReport.held());
            var mismatch = Reconciliation.audit(db.read(SPACE), Map.of(ME, 4999L, RIVAL, 5001L, OWNER, 5000L));
            assertFalse(mismatch.balanced());
            assertEquals(2, mismatch.discrepancies().size());
        }
    }

    @Test void lostPaymentResponseCannotBeRetriedUnderNewReference() {
        var file = dir.resolve("review.db");
        var key = new Key(SPACE, ME, "invoice-51");
        try (var db = new SqliteStore(file)) {
            new StoreContract(db, db, T0).begin();
            assertTrue(db.beginPayment(key, "provider-1", 153).firstAttempt());
            // Simulate a lost response after submission, before any acknowledgement.
        }
        try (var db = new SqliteStore(file); var second = new SqliteStore(file)) {
            var before = db.read(SPACE);
            var retry = second.beginPayment(key, "provider-2", 153);
            assertFalse(retry.firstAttempt());
            assertEquals(Status.PAYMENT_UNKNOWN, retry.entry().status());
            assertEquals("provider-1", retry.entry().reference());
            assertEquals(java.util.List.of(retry.entry()), db.pendingPayments(SPACE));
            assertThrows(IllegalArgumentException.class, () -> db.beginPayment(key, "provider-3", 154));
            assertThrows(IllegalArgumentException.class, () ->
                db.resolvePayment(key, "wrong", Status.PAID, "admin", "receipt-9"));
            var paid = db.resolvePayment(key, "provider-1", Status.PAID, "admin", "receipt-9");
            assertEquals(paid, second.resolvePayment(key, "provider-1", Status.PAID, "admin", "receipt-9"));
            assertThrows(IllegalStateException.class, () ->
                second.resolvePayment(key, "provider-1", Status.NOT_CHARGED, "admin", "conflict"));
            assertFalse(db.beginPayment(key, "provider-4", 153).firstAttempt());
            assertTrue(db.pendingPayments(SPACE).isEmpty());
            assertEquals(before, db.read(SPACE));
        }
    }

    @Test void reopenBetweenBargainingBiddingAndSettlement() {
        var expected = StoreContract.run(new MemoryStore(), new SequentialIdSource());
        var file = dir.resolve("market.sqlite");
        try (var db = new SqliteStore(file)) {
            new StoreContract(db, db, T0).begin();
        }
        AuctionId lot;
        try (var db = new SqliteStore(file)) {
            var mid = new StoreContract(db, db, T0.plus(Duration.ofDays(2)));
            lot = mid.bid();
            assertEquals(315, mid.m.held(SPACE, ME));
        }
        try (var db = new SqliteStore(file)) {
            new StoreContract(db, db, T0.plus(Duration.ofDays(3))).advance();
        }
        try (var db = new SqliteStore(file)) {
            var end = new StoreContract(db, db, T0.plus(Duration.ofDays(4)));
            assertEquals(expected, db.read(SPACE));
            assertEquals(443, end.m.receipt(SPACE, lot).orElseThrow().ownerIncome());
            assertEquals(0, end.n.scheduler().processDue(SPACE));
            assertEquals(0, db.read(new SpaceId("elsewhere")).revision());
            assertEquals(expected, db.read(SPACE));
        }
    }

    @Test void rollbackIncludesSequence() {
        var file = dir.resolve("rollback.db");
        try (var db = new SqliteStore(file)) {
            assertThrows(ArithmeticException.class, () -> db.transact(SPACE, world -> {
                db.next("event");
                throw new ArithmeticException();
            }));
        }
        try (var db = new SqliteStore(file)) {
            assertEquals("event-00000001", db.next("event"));
            assertEquals(0, db.read(SPACE).revision());
        }
    }

    @Test void upgradeV1KeepsReceiptsAndRejectsNewerSchema() throws Exception {
        var file = dir.resolve("upgrade.db");
        try (var db = new SqliteStore(file)) {
            new StoreContract(db, db, T0).begin();
        }
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + file); var s = conn.createStatement()) {
            s.execute("DROP TABLE delivery");
            s.execute("DROP TABLE payments");
            s.execute("PRAGMA user_version=1");
        }
        try (var db = new SqliteStore(file)) {
            var before = db.read(SPACE);
            var saved = before.receipts().get(new io.github.anderson131a.landcore.core.PurchaseStore.Key(ME, BUY));
            var afterRestart = new StoreContract(db, db, T0.plus(Duration.ofDays(1)));
            assertEquals(saved.receipt(), afterRestart.engine.confirm(SPACE, ME, BUY, EXPAND,
                    saved.command().quote(), saved.command().expectedRevision()));
            assertEquals(before, db.read(SPACE));
            assertEquals(1, db.deliver(SPACE, "migration", 1, e -> assertEquals(1, e.sequence())));
        }
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + file); var s = conn.createStatement()) {
            s.execute("PRAGMA user_version=99");
        }
        assertThrows(IllegalStateException.class, () -> new SqliteStore(file));
    }

    @Test void failedPublicationResumesAtUnacknowledgedEventAfterRestart() {
        var file = dir.resolve("outbox.db");
        var expected = StoreContract.run(new MemoryStore(), new SequentialIdSource());
        var received = new java.util.LinkedHashSet<String>();
        try (var db = new SqliteStore(file)) {
            StoreContract.run(db, db);
            assertThrows(IllegalStateException.class, () -> db.deliver(SPACE, "audit", 10, event -> {
                received.add(event.eventId());
                if (event.sequence() == 2) throw new IllegalStateException("lost acknowledgement");
            }));
            assertEquals(2, received.size());
        }
        try (var db = new SqliteStore(file)) {
            assertEquals(expected.events().size() - 1, db.deliver(SPACE, "audit", 1000,
                    event -> received.add(event.eventId())));
            assertEquals(expected.events().stream().map(e -> e.eventId()).toList(), java.util.List.copyOf(received));
            assertEquals(0, db.deliver(SPACE, "audit", 1, event -> fail("duplicate")));
            assertEquals(1, db.deliver(SPACE, "other", 1, event -> assertEquals(1, event.sequence())));
            assertEquals(expected, db.read(SPACE));
        }
    }

    @Test void backupRecoversPendingJobsAndReaderInvalidatesOldIndex() {
        var file = dir.resolve("live.db");
        var backup = dir.resolve("backup.db");
        try (var writer = new SqliteStore(file); var reader = new SqliteStore(file)) {
            // Both queries run at notice expiry, before and after the writer processes the job.
            var observer = new StoreContract(reader, reader, T0.plus(Duration.ofDays(2)));
            new StoreContract(writer, writer, T0).begin();
            assertEquals("DENY", observer.engine.can(SPACE, RIVAL, "BUILD", -4, 0).name());
            writer.backup(backup);
            assertThrows(IllegalStateException.class, () -> writer.backup(backup));
            new StoreContract(writer, writer, T0.plus(Duration.ofDays(2))).bid();
            assertEquals("ALLOW", observer.engine.can(SPACE, RIVAL, "BUILD", -4, 0).name());
        }
        try (var db = new SqliteStore(backup)) {
            var mid = new StoreContract(db, db, T0.plus(Duration.ofDays(2)));
            assertEquals(HOME, mid.engine.listInBounds(SPACE, SCOPE).getFirst().id());
            mid.bid();
            new StoreContract(db, db, T0.plus(Duration.ofDays(3))).advance();
            assertEquals(StoreContract.run(new MemoryStore(), new SequentialIdSource()), db.read(SPACE));
        }
    }
}
