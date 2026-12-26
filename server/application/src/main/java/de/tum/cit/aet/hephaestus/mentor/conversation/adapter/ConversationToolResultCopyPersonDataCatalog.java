package de.tum.cit.aet.hephaestus.mentor.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextChanges;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationSandboxCopies;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.PersonChannelWorkspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.StoredResults;
import de.tum.cit.aet.hephaestus.work.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** What other people's conversations read of the person's data is redacted, after every other step of the erasure. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@PersonDataStores(ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
public class ConversationToolResultCopyPersonDataCatalog implements PersonDataCatalog.MentorStores {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final ConversationRedaction redaction;
    private final ConversationContextChanges contextChanges;
    private final ConversationContextFence contextFence;
    private final ConversationSandboxCopies sandboxCopies;
    private final WorkspaceMemberships memberships;
    private final PersonChannelWorkspaces channelWorkspaces;
    private final Optional<OutlinePersonCopyScope> documentCopies;
    private final ConversationBasis basis;
    private final RecordedScmWork work;
    private final StoredResults results;

    @Override
    public List<PersonDataContributor> contributors() {
        return List.of(new ConversationToolResultCopyPersonDataStore(
                jdbc,
                mapper,
                redaction,
                contextChanges,
                contextFence,
                sandboxCopies,
                memberships,
                channelWorkspaces,
                documentCopies,
                basis,
                work,
                results));
    }
}
