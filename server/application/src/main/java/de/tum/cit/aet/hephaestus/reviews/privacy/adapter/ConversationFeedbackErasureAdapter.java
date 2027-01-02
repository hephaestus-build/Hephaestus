package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationFeedbackErasureAdapter implements ConversationFeedbackErasure {
    private final DerivedCheckEraser eraser;
    private final AccountIdentityQuery accounts;
    private final ObjectMapper mapper;

    @Override
    @Transactional
    public int eraseConversationFeedbackAboutUser(
            long ws, @Nullable Long account, @Nullable PersonCopyIdentity copied) {
        if (account == null && copied == null) return 0;
        return eraser.erase(
                ws,
                ErasedWork.THREADS.about(
                        account,
                        identities(account, copied),
                        copied == null ? null : mapper.writeValueAsString(copied)));
    }

    /** An answer names the provider account of a person. A disconnect ends the link, and the answer stays theirs. */
    private List<PersonIdentity> identities(@Nullable Long account, @Nullable PersonCopyIdentity copied) {
        var identities = new ArrayList<PersonIdentity>();
        if (account != null)
            for (var link : accounts.linksForAccounts(List.of(account)).getOrDefault(account, List.of()))
                identities.add(PersonIdentity.of(link.serverId(), link.providerUserKey(), link.providerTeamId()));
        if (copied != null) identities.add(new PersonIdentity(copied.serverId(), copied.subject(), copied.teamId()));
        return identities;
    }
}
