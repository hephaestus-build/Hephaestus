package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsent;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single authority on whether an <em>individual</em> may have their Slack messages ingested — the person layer
 * of the two-layer consent model. Built once so the person-firewall rule lives in exactly one place and cannot
 * diverge between the ingest write-path and any later projector.
 *
 * <p><strong>Deny-if-opted-out, allow-if-absent.</strong> A person who explicitly opted out
 * ({@code ingestion_opted_out = true}) is never ingested; a person with no consent row has made no opt-out and is
 * allowed unless a permanent person-erasure control denies processing. This is the correct default for the conversation purpose (legitimate interest with an individual opt-out),
 * and it composes with the two fail-closed layers above it in {@link SlackIngestService}: ingestion happens iff the
 * capability flag is on AND the channel is {@code ACTIVE} AND the author is NOT ingestion-opted-out.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackParticipantConsentGate {

    private final SlackParticipantConsentRepository participantConsentRepository;
    private final GitProviderRegistry providers;
    private final Removals removals;

    public SlackParticipantConsentGate(
            SlackParticipantConsentRepository participantConsentRepository,
            GitProviderRegistry providers,
            Removals removals) {
        this.participantConsentRepository = participantConsentRepository;
        this.providers = providers;
        this.removals = removals;
    }

    /**
     * The write gate of one message. A person who allowed their messages again lets in only what they send after that
     * choice: a history read must not bring back what they sent, or had deleted, while they refused.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean admitIngestionWrite(long workspaceId, String teamId, String slackUserId, String messageTs) {
        participantConsentRepository.lockDecision(workspaceId, teamId, slackUserId);
        return allowsIngestion(workspaceId, teamId, slackUserId)
                && participantConsentRepository
                        .findById(new SlackParticipantConsent.Id(workspaceId, teamId, slackUserId))
                        .map(choice -> SlackTs.isAfter(messageTs, choice.getDecidedAt()))
                        .orElse(true);
    }

    /**
     * The gate of an edit. It holds the decision as {@link #admitIngestionWrite} does, but compares no time: the edit can
     * change a message that is rightly stored from before the person's latest choice.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean admitEdit(long workspaceId, String teamId, String slackUserId) {
        participantConsentRepository.lockDecision(workspaceId, teamId, slackUserId);
        return allowsIngestion(workspaceId, teamId, slackUserId);
    }

    /** Whether the person may be kept as a member of a channel. It holds the decision, so an opt-out comes after. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean admitMember(long workspaceId, String teamId, String slackUserId) {
        participantConsentRepository.lockDecision(workspaceId, teamId, slackUserId);
        return allowsIngestion(workspaceId, teamId, slackUserId);
    }

    /**
     * @return {@code true} iff this Slack user is allowed to be ingested in this workspace — i.e. has NOT opted out.
     *     An absent consent row means no opt-out; a permanent person-erasure control still denies ingestion.
     */
    @Transactional(readOnly = true)
    public boolean ingestionAllowed(long workspaceId, String teamId, String slackUserId) {
        return allowsIngestion(workspaceId, teamId, slackUserId);
    }

    private boolean allowsIngestion(long workspaceId, String teamId, String slackUserId) {
        return !isErased(teamId, slackUserId)
                && !participantConsentRepository.blocksIngestion(workspaceId, teamId, slackUserId);
    }

    /** The permanent control of an erasure. It is separate from the reversible consent, and it holds in every workspace. */
    public boolean isErased(String teamId, String slackUserId) {
        return providers
                .findServerId("SLACK", "https://slack.com")
                .filter(provider -> removals.isRemoved(provider, slackUserId, teamId))
                .isPresent();
    }
}
