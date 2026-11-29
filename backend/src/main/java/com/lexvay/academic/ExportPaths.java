package com.lexvay.academic;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** What a path from a manifest or a source's configuration may look like before it is ever joined to a directory. */
final class ExportPaths {

    /** The control characters of both ranges and the marks that reorder the text around them, which can make a name read as another. */
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\u0080-\\u009f\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069]");
    private static final Pattern DRIVE = Pattern.compile("^[A-Za-z]:");

    private ExportPaths() {
    }

    /**
     * The segments of a relative path written with {@code /}. A path is refused when it is empty, absolute, written with a
     * backslash, has an empty, {@code .} or {@code ..} segment, or has a control character.
     */
    static List<String> segments(String path) {
        if (path == null || path.isBlank()) {
            throw new ExportRejected("A path is empty");
        }
        if (path.startsWith("/") || path.contains("\\") || CONTROL.matcher(path).find() || DRIVE.matcher(path).find()) {
            throw new ExportRejected("The path " + printable(path) + " is not a relative path of the export");
        }
        List<String> segments = Arrays.asList(path.split("/", -1));
        for (String segment : segments) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new ExportRejected("The path " + printable(path) + " leaves the export or is not normalized");
            }
        }
        return segments;
    }

    /** The path as it is shown in a message: control characters replaced, so a message holds one line. */
    static String printable(String path) {
        String clean = CONTROL.matcher(path).replaceAll("?");
        return "\"" + (clean.length() > 120 ? clean.substring(0, 120) + "..." : clean) + "\"";
    }
}
