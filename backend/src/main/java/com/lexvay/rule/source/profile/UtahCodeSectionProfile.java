package com.lexvay.rule.source.profile;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * A section of the Utah Code on {@code le.utah.gov}, as HTML or as its PDF twin. The text starts at the section's
 * heading or at its "Effective" or "Repealed" line, whichever comes first. The version label is the date-pair suffix of
 * a versioned file name, kept as written: its meaning is not asserted here, and no date is read from it (D-577, D-578).
 *
 * <p>The stable address of a section ({@code 58-60-S405.html}) is a shell: its script names the version file in force
 * ({@code versionDefault}) and the browser loads it. {@link #currentVersion} reads that name, so that the monitor follows a
 * new version of the section instead of reading an empty page or a pinned old file (RG-3c, D-806).
 */
@Component
public class UtahCodeSectionProfile extends UtahPageProfile {

    private static final Pattern START = Pattern.compile("^(?:\\d{1,2}[A-Z]?-\\d{1,3}[A-Za-z]?-\\d{1,4}(?:\\.\\d+)?\\.|(?:Effective|Repealed)\\b)");
    /** The shell's file name has no version in it: {@code 58-60-S405.html}, while a version file is {@code C58-60-S405_<number>.html}. */
    private static final Pattern SHELL_PATH = Pattern.compile("^/xcode/.+/\\d{1,2}[a-z]?-\\d{1,3}[a-z]?-s[\\w.]+\\.html$");
    private static final Pattern VERSION_DEFAULT = Pattern.compile("\\bversionDefault\\s*=\\s*\"(C[A-Za-z0-9.-]{1,60}_(\\d{1,40}))\"");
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
    public Optional<CurrentVersion> currentVersion(URI url, String html) {
        if (!SHELL_PATH.matcher(path(url)).matches()) {
            return Optional.empty();
        }
        Matcher named = VERSION_DEFAULT.matcher(html);
        return named.find() ? Optional.of(new CurrentVersion(url.resolve(named.group(1) + ".html"), named.group(2))) : Optional.empty();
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
