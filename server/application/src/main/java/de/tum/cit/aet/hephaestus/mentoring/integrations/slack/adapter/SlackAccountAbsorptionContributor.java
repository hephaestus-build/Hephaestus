package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackPersonalContextGrantRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(30)
public class SlackAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;
    private final SlackPersonalContextGrantRepository personalContext;

    public SlackAccountAbsorptionContributor(
            SlackMessageRepository messages,
            SlackThreadRepository threads,
            SlackPersonalContextGrantRepository personalContext) {
        this.messages = messages;
        this.threads = threads;
        this.personalContext = personalContext;
    }

    @Override
    @WorkspaceAgnostic("Verified account absorption moves that account across all its workspace source references")
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        messages.absorbAuthorAccount(claimedAccountId, unclaimedAccountId);
        threads.absorbParticipantAccount(claimedAccountId, unclaimedAccountId);
        // A grant is the choice of the account that made it, so it does not move.
        var _ = personalContext.deleteByAccountId(unclaimedAccountId);
    }

    @Override
    @WorkspaceAgnostic("Account absorption validates every moved Slack reference before source memberships are removed")
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        if (messages.existsByAuthorAccountId(unclaimedAccountId) || threads.containsAccount(unclaimedAccountId))
            throw new IllegalStateException("Slack account references remain after absorption");
    }
}
