package com.lexvay.academic;

/** Opens the export of one kind of source. */
public interface ExportConnector {

    AcademicSourceKind kind();

    /**
     * @throws ExportRejected when the location is refused (outside the drop root, a host key that is not the pinned one, a
     *                        refused login); any other failure to reach it is an unchecked exception worth retrying
     */
    ExportSession open(AcademicSource source);
}
