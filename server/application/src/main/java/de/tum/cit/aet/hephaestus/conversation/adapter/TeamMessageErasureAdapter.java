package de.tum.cit.aet.hephaestus.conversation.adapter;

import de.tum.cit.aet.hephaestus.conversation.TeamMessageRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountErasureContributor;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account erasure empties the account's team messages. It keeps the account as a tombstone, so no key cascades. A
 * workspace purge needs nothing here: the database deletes threads and messages with their project team.
 *
 * <p>Not part of {@link ConversationPersonDataCatalog}: the person-data inventory registers these messages one release
 * after their table.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamMessageErasureAdapter implements AccountErasureContributor {
    private final TeamMessageRepository messages;

    @Override
    @Transactional
    public void eraseAccount(long accountId) {
        messages.redactMessagesOfAuthor(accountId);
    }
}
