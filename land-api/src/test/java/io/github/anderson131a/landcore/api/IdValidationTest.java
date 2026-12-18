package io.github.anderson131a.landcore.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class IdValidationTest {

    @Test
    void acceptsPrintableValuesWithinLength() {
        assertEquals("valley", new SpaceId("valley").value());
        assertEquals("T1", new TerritoryId("T1").value());
        assertEquals("req-1", new RequestId("req-1").value());
        assertEquals(" ".repeat(Ids.MAX_LENGTH), new ActorId(" ".repeat(Ids.MAX_LENGTH)).value());
    }

    @Test
    void rejectsBlankValues() {
        assertThrows(NullPointerException.class, () -> new SpaceId(null));
        assertThrows(IllegalArgumentException.class, () -> new SpaceId(""));
        assertThrows(IllegalArgumentException.class, () -> new TerritoryId(""));
    }

    @Test
    void rejectsTooLongValues() {
        String tooLong = "x".repeat(Ids.MAX_LENGTH + 1);
        assertThrows(IllegalArgumentException.class, () -> new SpaceId(tooLong));
        assertThrows(IllegalArgumentException.class, () -> new RequestId(tooLong));
    }

    @Test
    void rejectsControlCharacters() {
        assertThrows(IllegalArgumentException.class, () -> new SpaceId("val\nley"));
        assertThrows(IllegalArgumentException.class, () -> new ActorId("p\u0000layer"));
        assertThrows(IllegalArgumentException.class, () -> new QuoteId("q\t1"));
    }

    @Test
    void typedIdsCompareByValueOnlyWithinType() {
        assertEquals(new SpaceId("a"), new SpaceId("a"));
        assertNotEquals(new SpaceId("a"), new ActorId("a"));
        assertEquals(new HoldId("h1").hashCode(), new HoldId("h1").hashCode());
    }
}
