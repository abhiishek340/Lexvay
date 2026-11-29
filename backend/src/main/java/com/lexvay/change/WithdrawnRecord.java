package com.lexvay.change;

/**
 * A course or a document an academic export withdrew, as the sync wrote its tombstone: the institution's own id for it, which
 * names every row of the record (every version of a document, D-692) and which the Changes screen reads back as a code or a
 * file name.
 */
public record WithdrawnRecord(Kind kind, String externalId) {

    public enum Kind {
        COURSE, DOCUMENT
    }
}
