package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Erases one person's due conversation entries for {@link ConversationRetentionSweeper}, as a delete erases them, in a
 * transaction bound to that person. A person who entered erasure after the page was read is passed over: the erasure
 * removes the entries.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
class ConversationRetentionErasure {
    private final ConversationRedaction redaction;
    private final AccountDirectory accounts;
    private final OwnerScope ownerScope;
    private final TransactionTemplate transaction;

    ConversationRetentionErasure(
            ConversationRedaction redaction,
            AccountDirectory accounts,
            OwnerScope ownerScope,
            PlatformTransactionManager transactionManager) {
        this.redaction = redaction;
        this.accounts = accounts;
        this.ownerScope = ownerScope;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Whether it erased the person's entries {@code ids} of the workspace. */
    boolean erase(long workspaceId, long accountId, List<UUID> ids) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!accounts.holdForRetention(accountId)) {
                return false;
            }
            ownerScope.ofJob(accountId);
            redaction.removeHistory(workspaceId, accountId, ids);
            return true;
        }));
    }
}
