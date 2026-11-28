package com.lexvay.rule.source.profile;

import com.lexvay.document.ExtractedPage;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The profile of every source no other profile knows: the whole extracted text is the operative text, and nothing is
 * read from it. This is how a source was monitored before profiles existed, so its baseline hash is unchanged (D-577).
 */
@Component
public class GenericPageProfile implements SourceProfile {

    public static final String NAME = "GENERIC";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean handles(URI url) {
        return true;
    }

    @Override
    public Profiled profile(URI url, List<ExtractedPage> pages, LocalDate observedOn) {
        return new Profiled(PageText.join(pages), List.of(), null, List.of(), null);
    }
}
