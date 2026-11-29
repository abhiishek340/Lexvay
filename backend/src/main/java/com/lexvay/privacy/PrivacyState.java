package com.lexvay.privacy;

import java.util.List;

/** The newest privacy event of a document, with the rule codes that flagged it. Never the matched text. */
public record PrivacyState(PrivacyEventKind kind, List<String> reasons) {

    public boolean held() {
        return kind.holds();
    }
}
