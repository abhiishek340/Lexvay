package com.lexvay.academic;

/** Where an institution leaves its export: a folder under the server's drop root, or a read-only SFTP account. */
public enum AcademicSourceKind {
    DROP_FOLDER, SFTP
}
