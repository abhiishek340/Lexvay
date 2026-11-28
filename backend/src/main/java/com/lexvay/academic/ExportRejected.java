package com.lexvay.academic;

import com.lexvay.job.PermanentJobFailure;

/**
 * An export that is refused: a manifest that breaks the contract, a file that is not what the manifest says, a path that
 * leaves the export, a host key that is not the pinned one. Waiting does not change the answer, so the sync fails at once.
 * The message names ids and paths, never the content of a document.
 */
public class ExportRejected extends PermanentJobFailure {

    public ExportRejected(String message) {
        super(message);
    }

    public ExportRejected(String message, Throwable cause) {
        super(message, cause);
    }
}
