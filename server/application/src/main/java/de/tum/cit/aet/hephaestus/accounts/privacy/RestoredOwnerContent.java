package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredConversationDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
final class RestoredOwnerContent {
    private static final int PAGE_SIZE = 256;

    private final JdbcTemplate jdbc;
    private final RestoredMessageDeletions messages;
    private final RestoredConversationDeletions conversations;
    private final List<RestoredRecordDeletions> records;

    RestoredOwnerContent(
            JdbcTemplate jdbc,
            RestoredMessageDeletions messages,
            RestoredConversationDeletions conversations,
            List<RestoredRecordDeletions> records) {
        this.jdbc = jdbc;
        this.messages = messages;
        this.conversations = conversations;
        this.records = records;
    }

    void deleteAgain(
            List<PersonDataRecovery.MessageDeletion> deletedMessages,
            List<PersonDataRecovery.ConversationDeletion> deletedConversations,
            Set<UUID> recordIds) {
        // A deletion also takes derived answers. It must see the question before an edit redacts it.
        for (var message : deletedMessages)
            if (message.beforeRevision() == null) messages.deleteAgain(message.workspaceId(), message.entryId());
        for (var deletion : deletedConversations)
            conversations.deleteAgain(
                    deletion.workspaceId(), deletion.accountId(), deletion.through(), deletion.entryIds());
        for (var message : deletedMessages) {
            @Nullable Long beforeRevision = message.beforeRevision();
            if (beforeRevision != null)
                messages.eraseBeforeRevision(message.workspaceId(), message.entryId(), beforeRevision);
        }
        if (recordIds.isEmpty()) return;

        // The manifest has record IDs only. Each owning adapter checks them under each account's row policy.
        long afterId = 0L;
        while (true) {
            var page = jdbc.query(
                    "SELECT id FROM account WHERE id > ? ORDER BY id LIMIT ?",
                    (rs, row) -> rs.getLong(1),
                    afterId,
                    PAGE_SIZE);
            if (page.isEmpty()) return;
            for (long accountId : page) for (var owner : records) owner.deleteAgain(accountId, recordIds);
            afterId = page.getLast();
        }
    }
}
