package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentor.slack.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadDiscussion;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackChannelReaders implements ChannelReaders {
    private static final int PAGE_SIZE = 200;
    private static final int MAX_PAGES = 10;

    private final MessageTeams teams;
    private final MessageRequests requests;
    private final SlackThreadRepository threads;
    private final GitProviderRegistry providers;
    private final AccountIdentityQuery identities;
    private final AccountMembershipQuery memberships;
    private final SlackParticipantConsentGate consent;
    private final SlackMessageService slack;
    private final TransactionOperations transactions;

    // A cached yes would outlive a departure. Remember only refusals, never a page of members.
    private final Cache<Reader, Boolean> refusals = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(Duration.ofMinutes(2))
            .build();

    private record Reader(
            MessageTeam team,
            String channel,
            IdentityView identity,
            @Nullable UUID consentId,
            @Nullable Instant ingestAfter) {}

    @Override
    public Optional<Proof> check(long workspaceId, long reader, long threadId) {
        return Optional.ofNullable(
                checkBatch(workspaceId, reader, List.of(threadId)).get(threadId));
    }

    @Override
    public Map<Long, Proof> checkBatch(long workspaceId, long reader, Collection<Long> threadIds) {
        if (TransactionSynchronizationManager.isActualTransactionActive() || reader <= 0) return Map.of();
        var checks = new HashMap<Reader, Boolean>();
        var proofs = new HashMap<Long, Proof>();
        var budget = new Budget();
        for (long threadId : threadIds) {
            Reader candidate = transactions.execute(status -> candidate(workspaceId, reader, threadId));
            if (candidate == null || refusals.getIfPresent(candidate) != null) continue;
            if (!checks.containsKey(candidate) && checks.size() >= 10) continue;
            if (!checks.computeIfAbsent(candidate, key -> allowed(workspaceId, key, budget))) continue;
            proofs.put(
                    threadId,
                    (account, current, place) -> reader == account
                            && candidate.team().equals(current)
                            && candidate.channel().equals(place)
                            && candidate.equals(candidate(workspaceId, account, threadId)));
        }
        return Map.copyOf(proofs);
    }

    private static final class Budget {
        private int remaining = MAX_PAGES;
    }

    @Override
    public Map<String, SlackMessageDetails> confirm(
            MessageTeam team, String channel, ThreadDiscussion.Discussion discussion) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return Map.of();
        var grant = grant(team.workspaceId(), team);
        if (grant == null) return Map.of();
        var root = discussion.threadTs();
        var page = slack.currentPage(grant, channel, root).orElse(null);
        if (page == null) return Map.of();
        var confirmed = new HashMap<String, SlackMessageDetails>();
        var seen = new HashSet<String>();
        for (var row : page.messages()) {
            if (row == null || row.getTs() == null || !seen.add(row.getTs())) return Map.of();
            if (!root.equals(row.getThreadTs() == null ? row.getTs() : row.getThreadTs())) continue;
            var exact = discussion.messages().stream()
                    .anyMatch(turn -> turn.ts().equals(row.getTs())
                            && turn.author().equals(row.getUser())
                            && turn.text().equals(row.getText())
                            && turn.edited() == (row.getEdited() != null));
            if (!exact) continue;
            var details = SlackMessageDetails.observed(row, team.teamId(), channel, page.scopes());
            if (details != null) confirmed.put(row.getTs(), details);
        }
        return Map.copyOf(confirmed);
    }

    private @Nullable MessageGrant grant(long workspaceId, MessageTeam team) {
        var grant = requests.findWithBot(
                        workspaceId, team.connection().connectionId(), team.teamId(), ConnectionPurpose.WORK)
                .orElse(null);
        if (grant == null
                || grant.workspaceId() != workspaceId
                || !grant.teamId().equals(team.teamId())
                || grant.connectionId() != team.connection().connectionId()
                || grant.lifecycleGeneration() != team.connection().lifecycleGeneration()) return null;
        return grant;
    }

    private boolean allowed(long workspaceId, Reader candidate, Budget budget) {
        var grant = grant(workspaceId, candidate.team());
        if (grant == null) return false;
        String channel = candidate.channel();
        return switch (slack.channelAccess(grant, channel, candidate.identity().providerUserKey())) {
            case UNAVAILABLE -> false;
            case PUBLIC -> true;
            case PRIVATE -> isMember(grant, candidate, budget);
        };
    }

    private @Nullable Reader candidate(long workspaceId, long account, long threadId) {
        var thread = threads.findConsentedCandidateRow(workspaceId, threadId).orElse(null);
        Long source = thread == null ? null : thread.getConnectionId();
        if (thread == null
                || source == null
                || thread.getConsentId() == null
                || thread.getIngestAfter() == null
                || !memberships.isActiveMember(workspaceId, account)) return null;
        var team = teams.findUse(workspaceId, source).allowed().orElse(null);
        if (team == null
                || team.workspaceId() != workspaceId
                || team.teamId().isBlank()
                || team.connection().connectionId() != source
                || thread.getWorkspaceId() != workspaceId
                || thread.getThreadId() != threadId
                || !team.teamId().equals(thread.getSlackTeamId())
                || thread.getSlackChannelId().isBlank()
                || Arrays.stream(thread.getParticipantAccountIds()).noneMatch(id -> id == account)) return null;
        var identity = link(account, team);
        return identity == null
                ? null
                : new Reader(
                        team, thread.getSlackChannelId(), identity, thread.getConsentId(), thread.getIngestAfter());
    }

    private @Nullable IdentityView link(long account, MessageTeam team) {
        var provider = providers.findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        if (provider.isEmpty()) return null;
        var links = identities.activeLinksForAccount(account).stream()
                .filter(row ->
                        provider.get().equals(row.providerId()) && team.teamId().equals(row.providerTeamId()))
                .toList();
        if (links.size() != 1) return null;
        var identity = links.getFirst();
        String subject = identity.providerUserKey();
        if (subject.isBlank()
                || identities
                        .resolveActiveAccountId(identity.providerId(), subject, team.teamId())
                        .filter(id -> id == account)
                        .isEmpty()
                || !consent.ingestionAllowed(team.workspaceId(), team.teamId(), subject)) return null;
        return identity;
    }

    private boolean isMember(MessageGrant grant, Reader candidate, Budget budget) {
        var cursors = new HashSet<String>();
        String cursor = null;
        try {
            while (budget.remaining > 0) {
                budget.remaining--;
                var response = slack.memberPageOnce(grant, candidate.channel(), cursor, PAGE_SIZE);
                if (response.members().contains(candidate.identity().providerUserKey())) return true;
                cursor = response.nextCursor();
                if (cursor == null) {
                    refusals.put(candidate, true);
                    return false;
                }
                if (!cursors.add(cursor)) return false;
            }
            return false;
        } catch (SlackSendException | CredentialUnreadableException | MissingCredentialKeyException unavailable) {
            return false;
        }
    }
}
