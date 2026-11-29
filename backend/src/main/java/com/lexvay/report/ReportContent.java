package com.lexvay.report;

import java.util.List;

/**
 * What goes into the evidence report, independent of the PDF layout. {@code notAssessed} are the requirements of the rule version that
 * the determination does not assess, listed after the assessed ones (LAW-3); empty when the rule has none.
 */
record ReportContent(String title, List<String[]> header, List<Item> items, List<Item> notAssessed, String footer) {

    record Item(String heading, List<String> lines) {
    }
}
