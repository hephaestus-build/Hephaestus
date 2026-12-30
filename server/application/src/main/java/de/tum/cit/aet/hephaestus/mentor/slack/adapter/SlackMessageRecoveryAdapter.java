package de.tum.cit.aet.hephaestus.mentor.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredSlackMessageChanges;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Uses the repository directly, so erasure recovery works while Slack is turned off. */
@Component
class SlackMessageRecoveryAdapter implements RestoredSlackMessageChanges {
    private final SlackMessageRepository messages;

    private final SlackThreadRepository threads;

    SlackMessageRecoveryAdapter(SlackMessageRepository messages, SlackThreadRepository threads) {
        this.threads = threads;
        this.messages = messages;
    }

    @Override
    @Transactional
    public boolean eraseAgain(long workspaceId, long messageId, boolean deleted) {
        boolean changed = (deleted
                        ? messages.tombstoneAgain(workspaceId, messageId, Instant.now())
                        : messages.eraseEditedText(workspaceId, messageId))
                > 0;
        if (changed && deleted)
            threads.lockForMessage(workspaceId, messageId).ifPresent(id -> threads.recount(workspaceId, id));
        return changed;
    }
}
