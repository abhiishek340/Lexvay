package com.lexvay.program;

/** Whether a new course version joins the "Required courses" or "Electives" pathway group of its catalog year (D-588). */
public enum GroupPlacement {
    /** It joins, and the group is made first when needed. This is what a person adding a course gets. */
    AUTOMATIC,
    /** The caller places it, because it states the pathway groups itself (an export that lists them, D-601). */
    NONE
}
