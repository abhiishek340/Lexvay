package com.lexvay.privacy;

/** What happened to a document's privacy state. The newest event is the state; no event means clean. */
public enum PrivacyEventKind {
    /** The screen found student data; the document is held until an administrator decides. */
    SCREEN_FLAGGED,
    /** An administrator looked at the held document and found no student data. */
    CONFIRMED_CLEAN,
    /** An administrator withdrew the document because it holds student data. Not an academic export's withdrawal (AC-2b). */
    WITHDRAWN;

    /** A held document is out of search, out of prompts and out of packages. */
    public boolean holds() {
        return this != CONFIRMED_CLEAN;
    }
}
