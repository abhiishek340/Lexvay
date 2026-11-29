package com.lexvay.rule.source.profile;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * A licensing page of the Division of Professional Licensing, on {@code commerce.utah.gov/dopl/} (the old host,
 * {@code dopl.utah.gov}, redirects there). The page opens with the board's menu, a list of links that is longer than
 * the text and changes when the division adds a page; the text starts at the page's own heading, "Apply for a ...
 * License", and its last lines are the translation widget (D-723). The page carries no number, version label or date
 * that is a legal date, so it has none to give: it exists so that the menu is not read as the board's guidance.
 */
@Component
public class UtahDoplPageProfile extends UtahPageProfile {

    /** "Apply for a Clinical Mental Health Counselor License", not the menu's own "Apply for a License". */
    private static final Pattern START = Pattern.compile("^Apply for an? .+ License$");

    @Override
    public String name() {
        return "utah-dopl-page-1";
    }

    /** The "Apply for a License" pages of a board; the site's other pages and its uploaded files are read as before. */
    @Override
    public boolean handles(URI url) {
        String host = host(url);
        String path = path(url);
        return (host.equals("commerce.utah.gov") && path.startsWith("/dopl/") || host.equals("dopl.utah.gov"))
                && path.contains("/apply-for-a-license/");
    }

    @Override
    protected Pattern start() {
        return START;
    }

    @Override
    protected List<String> identifiers(List<String> lines) {
        return Identifiers.together(Identifiers.codeSections(lines), Identifiers.adminRules(lines));
    }

    @Override
    protected String versionKey(URI url, List<String> lines) {
        return null;
    }
}
