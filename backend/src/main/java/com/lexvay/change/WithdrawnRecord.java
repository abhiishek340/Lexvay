package com.lexvay.change;

import java.util.UUID;

/**
 * A course or a document an academic export withdrew, as the sync wrote its tombstone: the Lexvay record and the institution's
 * own id for it, which the Changes screen reads back as a code or a file name.
 */
public record WithdrawnRecord(Kind kind, UUID entityId, String externalId) {

    public enum Kind {
        COURSE, DOCUMENT
    }
}
