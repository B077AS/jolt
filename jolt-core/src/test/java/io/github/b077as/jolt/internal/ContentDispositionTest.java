package io.github.b077as.jolt.internal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentDispositionTest {

    @Test
    void attachmentIsRecognisedWhateverItsCase() {
        assertTrue(ContentDisposition.isAttachment("attachment"));
        assertTrue(ContentDisposition.isAttachment("  Attachment; filename=a.txt"));
        assertFalse(ContentDisposition.isAttachment("inline; filename=a.txt"));
        assertFalse(ContentDisposition.isAttachment(null));
    }

    @Test
    void aQuotedOrBareNameIsRead() {
        assertEquals("a b;c.txt", ContentDisposition.fileName("attachment; filename=\"a b;c.txt\""));
        assertEquals("say \"hi\".txt", ContentDisposition.fileName("attachment; filename=\"say \\\"hi\\\".txt\""));
        assertEquals("report.csv", ContentDisposition.fileName("attachment; FileName = report.csv ; size=3"));
    }

    @Test
    void theEncodedNameWins() {
        assertEquals("né+1 €.txt", ContentDisposition.fileName(
                "attachment; filename=\"fallback.txt\"; filename*=UTF-8''n%C3%A9+1%20%E2%82%AC.txt"));
        assertEquals("fallback.txt", ContentDisposition.fileName("attachment; filename*=nonsense; filename=fallback.txt"));
        assertEquals("fallback.txt", ContentDisposition.fileName("attachment; filename*=no-such-charset''x; filename=fallback.txt"));
    }

    @Test
    void noNameIsNull() {
        assertNull(ContentDisposition.fileName(null));
        assertNull(ContentDisposition.fileName("attachment"));
        assertNull(ContentDisposition.fileName("attachment; filename=\"\""));
    }
}
