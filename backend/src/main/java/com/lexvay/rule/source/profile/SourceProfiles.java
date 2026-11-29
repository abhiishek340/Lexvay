package com.lexvay.rule.source.profile;

import java.net.URI;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Picks the profile of an address: the first that handles its host and path, in the fixed order of the constructor, and the generic
 * profile when none does. There is no per-source setting; the address decides (D-577).
 */
@Component
public class SourceProfiles {

    private final List<SourceProfile> inOrder;

    public SourceProfiles(UtahCodeSectionProfile code, UtahAdminRuleProfile adminRule, UtahBulletinFilingProfile bulletin,
                          UtahDoplPageProfile doplPage, GenericPageProfile generic) {
        this.inOrder = List.of(code, adminRule, bulletin, doplPage, generic);
    }

    public SourceProfile select(URI url) {
        return inOrder.stream().filter(profile -> profile.handles(url)).findFirst().orElseThrow();
    }
}
