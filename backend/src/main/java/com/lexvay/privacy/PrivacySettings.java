package com.lexvay.privacy;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What a tenant tells the screen about itself. {@code studentIdMasks}: shapes of its student identifiers, where {@code #}
 * stands for a digit, {@code @} for a letter and every other character for itself ({@code U#######}). A mask is not a
 * regular expression, so no mask can make the screen slow. {@code staffEmailDomains}: domains whose addresses are
 * staff addresses; with none, every address is not (the screen fails closed).
 */
public record PrivacySettings(List<String> studentIdMasks, List<String> staffEmailDomains) {

    public static final PrivacySettings NONE = new PrivacySettings(List.of(), List.of());

    static final int MAX_ENTRIES = 50;
    private static final Pattern MASK = Pattern.compile("[#@A-Za-z0-9-]{4,32}");
    private static final Pattern DOMAIN = Pattern.compile("[a-z0-9-]+(\\.[a-z0-9-]+)+");
    private static final int MIN_DIGITS_IN_MASK = 5;

    public PrivacySettings {
        studentIdMasks = List.copyOf(studentIdMasks);
        staffEmailDomains = List.copyOf(staffEmailDomains);
    }

    /** The settings a person typed, checked and normalised (domains in lower case, without duplicates). */
    public static PrivacySettings validated(List<String> masks, List<String> domains) {
        if (masks == null || domains == null || masks.size() > MAX_ENTRIES || domains.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Give at most " + MAX_ENTRIES + " student-ID masks and " + MAX_ENTRIES + " staff domains");
        }
        for (String mask : masks) {
            if (mask == null || !MASK.matcher(mask).matches() || mask.chars().filter(c -> c == '#').count() < MIN_DIGITS_IN_MASK) {
                throw new IllegalArgumentException("A student-ID mask is 4 to 32 letters, digits and hyphens, with # for a digit "
                        + "and @ for a letter, and at least " + MIN_DIGITS_IN_MASK + " digits");
            }
        }
        List<String> normalised = domains.stream().map(d -> d == null ? "" : d.strip().toLowerCase(Locale.ROOT)).distinct().toList();
        if (normalised.stream().anyMatch(d -> !DOMAIN.matcher(d).matches())) {
            throw new IllegalArgumentException("A staff email domain looks like example.edu");
        }
        return new PrivacySettings(masks.stream().distinct().toList(), normalised);
    }
}
