package io.github.anderson131a.landcore.testkit;

import java.nio.file.*;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MixedStressTest {
    @Test void deterministicOrdersCoverRejectionsAndBothEndings(@TempDir Path dir) throws Exception {
        var stress = new MixedStress();
        var first = stress.run(808, 12, dir);
        assertEquals(first, stress.run(808, 12, dir));
        assertEquals(12, first.settled() + first.cancelled());
        assertTrue(first.cancelled() > 0 && first.settled() > 0);
        assertTrue(first.rejected() > 0 && first.withdrawn() > 0 && first.replaced() > 0);
        assertTrue(first.partial() > 0);
        try (var files = Files.list(dir)) { assertEquals(0, files.count()); }
    }

    @Test void staleIncomeIsReducedToOneDeletionMinimalWitness(@TempDir Path dir) throws Exception {
        var stress = new MixedStress();
        var path = dir.resolve("stale.json");
        var trace = stress.captureIncome(808, -1, path);
        assertEquals(trace, stress.reproduce(path));
        assertTrue(trace.reduced().size() < trace.original().size());
        assertFalse(trace.reduced().isEmpty());
        for (int i = 0; i < trace.reduced().size(); i++) {
            var trial = new ArrayList<>(trace.reduced());
            trial.remove(i);
            assertNotEquals(trace.failure(), stress.check(trace.seed(), trial, trace.expectedIncome()));
        }
        var tampered = Files.readString(path).replace("\"seed\" : 808", "\"seed\" : 809");
        Files.writeString(path, tampered);
        assertThrows(IllegalArgumentException.class, () -> stress.reproduce(path));
    }
}
