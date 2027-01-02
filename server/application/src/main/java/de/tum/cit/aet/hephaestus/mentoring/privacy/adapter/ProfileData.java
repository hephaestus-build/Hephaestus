package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationAccountErasure;
import de.tum.cit.aet.hephaestus.mentoring.privacy.export.ConversationContent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.profile.Profiles;
import de.tum.cit.aet.hephaestus.profile.privacy.ProfileRemovalAdapter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** The profile of a person in the export and the erasure of the Mentor. Profile is below the Mentor. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProfileData implements ConversationContent, ConversationAccountErasure {
    private final Profiles profiles;
    private final ProfileRemovalAdapter removed;

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        return profiles.sections(accountId, mapper);
    }

    @Override
    public void eraseAccount(long accountId) {
        removed.eraseAccount(accountId);
    }
}
