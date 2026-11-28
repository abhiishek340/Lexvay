package com.lexvay.academic;

/** Read-only access to one export directory for the length of a sync. */
public interface ExportSession extends AutoCloseable {

    /**
     * The bytes of a file of the export. {@code relativePath} stays inside the export directory (no {@code ..}, no absolute
     * path, no symbolic link on the way) and names a regular file of at most {@code maxBytes}.
     *
     * @throws ExportRejected when the path is not allowed, the file is missing, is not a regular file or is too large
     */
    byte[] read(String relativePath, long maxBytes);

    @Override
    void close();
}
