package com.lexvay.rule.source.profile;

import java.net.URI;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * A section of the Utah Code on {@code le.utah.gov}, as HTML or as its PDF twin. The text starts at the section's
 * heading or at its "Effective" or "Repealed" line, whichever comes first. The version label is the date-pair suffix of
 * a versioned file name, kept as written: its meaning is not asserted here, and no date is read from it (D-577, D-578).
 */
@Component
public class UtahCodeSectionProfile extends UtahPageProfile {

    private static final Pattern START = Pattern.compile("^(?:\\d{1,2}[A-Z]?-\\d{1,3}[A-Za-z]?-\\d{1,4}(?:\\.\\d+)?\\.|(?:Effective|Repealed)\\b)");
    private static final Pattern FILE_SUFFIX = Pattern.compile("_(\\d{1,40})\\.(?:html?|pdf)$");

    @Override
    public String name() {
        return "utah-code-section-2";
    }

    @Override
    public boolean handles(URI url) {
        return host(url).equals("le.utah.gov") && path(url).startsWith("/xcode/");
    }

    @Override
    protected Pattern start() {
        return START;
    }

    @Override
    protected List<String> identifiers(List<String> lines) {
        return Identifiers.codeSections(lines);
    }

    @Override
    protected String versionKey(URI url, List<String> lines) {
        Matcher suffix = FILE_SUFFIX.matcher(path(url));
        return suffix.find() ? suffix.group(1) : null;
    }
}
