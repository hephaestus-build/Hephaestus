package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.adapter;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain.SlackDirectMessageGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(30)
public class SlackAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;
    private final SlackDirectMessageGrants directMessage;

    public SlackAccountAbsorptionContributor(
            SlackMessageRepository messages, SlackThreadRepository threads, SlackDirectMessageGrants directMessage) {
        this.messages = messages;
        this.threads = threads;
        this.directMessage = directMessage;
    }

    @Override
    @WorkspaceAgnostic("Verified account absorption moves that account across all its workspace source references")
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        messages.absorbAuthorAccount(claimedAccountId, unclaimedAccountId);
        threads.absorbParticipantAccount(claimedAccountId, unclaimedAccountId);
        // A grant is the choice of the account that made it, so it does not move.
        var _ = directMessage.deleteByAccountId(unclaimedAccountId);
    }

    @Override
    @WorkspaceAgnostic("Account absorption validates every moved Slack reference before source memberships are removed")
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        if (messages.existsByAuthorAccountId(unclaimedAccountId) || threads.containsAccount(unclaimedAccountId))
            throw new IllegalStateException("Slack account references remain after absorption");
    }
}
