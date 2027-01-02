package de.tum.cit.aet.hephaestus.context.integrations.slack.access.domain;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(30)
@Transactional(propagation = Propagation.MANDATORY)
@OwnerScope.StoredOwnerOperation
class SlackAccountAbsorptionContributor implements AccountAbsorptionContributor {
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;
    private final SlackDirectMessageGrants directMessage;
    private final ActorPlaces places;

    public SlackAccountAbsorptionContributor(
            SlackMessageRepository messages,
            SlackThreadRepository threads,
            SlackDirectMessageGrants directMessage,
            ActorPlaces places) {
        this.messages = messages;
        this.threads = threads;
        this.directMessage = directMessage;
        this.places = places;
    }

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        // A pending change needs the binding of its own workspace.
        messages.flush();
        places.inOwnWorkspaces(workspace -> {
            messages.absorbAuthorAccount(workspace, claimedAccountId, unclaimedAccountId);
            threads.absorbParticipantAccount(workspace, claimedAccountId, unclaimedAccountId);
        });
        // A grant is the choice of the account that made it, so it does not move.
        var _ = directMessage.deleteByAccountId(unclaimedAccountId);
    }

    @Override
    public void finish(long claimedAccountId, long unclaimedAccountId) {
        messages.flush();
        places.inOwnWorkspaces(workspace -> {
            if (messages.existsByWorkspaceIdAndAuthorAccountId(workspace, unclaimedAccountId)
                    || threads.containsAccount(workspace, unclaimedAccountId))
                throw new IllegalStateException("Slack account references remain after absorption");
        });
    }
}
