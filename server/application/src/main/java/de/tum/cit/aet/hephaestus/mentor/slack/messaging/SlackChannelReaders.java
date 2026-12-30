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
        return checkBatch(workspaceId, reader, List.of(threadId)).map(batch -> (account, team, channel) -> {
            if (account != reader) return false;
            var checked = batch.recheck().get(threadId);
            return checked != null
                    && checked.team().equals(team)
                    && checked.thread().getSlackChannelId().equals(channel);
        });
    }

    @Override
    public Optional<Batch> checkBatch(long workspaceId, long reader, Collection<Long> threadIds) {
        if (TransactionSynchronizationManager.isActualTransactionActive() || reader <= 0 || threadIds.isEmpty())
            return Optional.empty();
        var requested = new HashSet<>(threadIds);
        var rows = transactions.execute(status -> candidates(workspaceId, reader, requested));
        if (rows == null || rows.isEmpty()) return Optional.empty();
        var checks = new HashMap<Reader, Boolean>();
        var authorized = new HashMap<Long, Reader>();
        var budget = new Budget();
        rows.forEach((id, row) -> {
            var candidate = row.reader();
            if (refusals.getIfPresent(candidate) != null || (!checks.containsKey(candidate) && checks.size() >= 10))
                return;
            if (checks.computeIfAbsent(candidate, key -> allowed(workspaceId, key, budget)))
                authorized.put(id, candidate);
        });
        if (authorized.isEmpty()) return Optional.empty();
        return Optional.of(() -> {
            var result = new HashMap<Long, Checked>();
            candidates(workspaceId, reader, authorized.keySet()).forEach((id, current) -> {
                if (current.reader().equals(authorized.get(id)))
                    result.put(id, new Checked(current.reader().team(), current.thread()));
            });
            return Map.copyOf(result);
        });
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

    private record Candidate(Reader reader, SlackThreadRepository.SettledCandidateRow thread) {}

    private record Link(MessageTeam team, IdentityView identity) {}

    private Map<Long, Candidate> candidates(long workspaceId, long account, Collection<Long> ids) {
        if (!memberships.isActiveMember(workspaceId, account)) return Map.of();
        var links = new HashMap<Long, Optional<Link>>();
        var candidates = new HashMap<Long, Candidate>();
        for (var thread : threads.findConsentedCandidates(workspaceId, ids)) {
            var source = thread.getConnectionId();
            if (source == null
                    || thread.getConsentId() == null
                    || thread.getIngestAfter() == null
                    || thread.getWorkspaceId() != workspaceId
                    || !ids.contains(thread.getThreadId())
                    || thread.getSlackChannelId().isBlank()
                    || Arrays.stream(thread.getParticipantAccountIds()).noneMatch(id -> id == account)) continue;
            var linked = links.computeIfAbsent(
                            source,
                            id -> teams.findUse(workspaceId, id)
                                    .allowed()
                                    .filter(team -> team.workspaceId() == workspaceId
                                            && !team.teamId().isBlank()
                                            && team.connection().connectionId() == id)
                                    .flatMap(team -> Optional.ofNullable(link(account, team))
                                            .map(identity -> new Link(team, identity))))
                    .orElse(null);
            if (linked == null || !linked.team().teamId().equals(thread.getSlackTeamId())) continue;
            var reader = new Reader(
                    linked.team(),
                    thread.getSlackChannelId(),
                    linked.identity(),
                    thread.getConsentId(),
                    thread.getIngestAfter());
            candidates.put(thread.getThreadId(), new Candidate(reader, thread));
        }
        return candidates;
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
