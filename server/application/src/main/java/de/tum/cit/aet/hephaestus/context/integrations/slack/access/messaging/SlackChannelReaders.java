package de.tum.cit.aet.hephaestus.context.integrations.slack.access.messaging;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery.IdentityView;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.Standing;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackChannelReaders implements ChannelReaders {
    private static final int PAGE_SIZE = 200;
    private static final int MAX_PAGES = 10;
    private static final String KNOWN = SlackChannelReaders.class.getName() + ".known";

    /** A page waits for the answer about every channel together. */
    private static final Duration DEADLINE = Duration.ofSeconds(2);

    /** A request can wait for other work much longer than it reads, so it does not keep an answer until it ends. */
    private static final Duration KEPT = Duration.ofSeconds(5);

    private final MessageTeams teams;
    private final MessageRequests requests;
    private final SlackThreadRepository threads;
    private final SlackMonitoredChannelRepository channels;
    private final GitProviderRegistry providers;
    private final AccountIdentityQuery identities;
    private final AccountMembershipQuery memberships;
    private final SlackParticipantConsentGate consent;
    private final SlackMessageService slack;
    private final TransactionOperations transactions;

    private final AsyncTaskExecutor providerQuestionExecutor;
    private final Ticker clock;

    // A cached yes would outlive a departure. Remember only refusals, never a page of members.
    private final Cache<Reader, Boolean> refusals = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(Duration.ofMinutes(2))
            .build();

    @Autowired
    SlackChannelReaders(
            MessageTeams teams,
            MessageRequests requests,
            SlackThreadRepository threads,
            SlackMonitoredChannelRepository channels,
            GitProviderRegistry providers,
            AccountIdentityQuery identities,
            AccountMembershipQuery memberships,
            SlackParticipantConsentGate consent,
            SlackMessageService slack,
            TransactionOperations transactions,
            @Qualifier("providerQuestionExecutor") AsyncTaskExecutor providerQuestionExecutor) {
        this(
                teams,
                requests,
                threads,
                channels,
                providers,
                identities,
                memberships,
                consent,
                slack,
                transactions,
                providerQuestionExecutor,
                Ticker.systemTicker());
    }

    SlackChannelReaders(
            MessageTeams teams,
            MessageRequests requests,
            SlackThreadRepository threads,
            SlackMonitoredChannelRepository channels,
            GitProviderRegistry providers,
            AccountIdentityQuery identities,
            AccountMembershipQuery memberships,
            SlackParticipantConsentGate consent,
            SlackMessageService slack,
            TransactionOperations transactions,
            AsyncTaskExecutor providerQuestionExecutor,
            Ticker clock) {
        this.clock = clock;
        this.teams = teams;
        this.requests = requests;
        this.threads = threads;
        this.channels = channels;
        this.providers = providers;
        this.identities = identities;
        this.memberships = memberships;
        this.consent = consent;
        this.slack = slack;
        this.transactions = transactions;
        this.providerQuestionExecutor = providerQuestionExecutor;
    }

    private record Reader(
            MessageTeam team, String channel, IdentityView identity, UUID consentId, Instant ingestAfter) {
        Channel address(boolean restricted) {
            return new Channel(team.connection().connectionId(), team.teamId(), channel, restricted);
        }
    }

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
        if (unanswerable(reader) || threadIds.isEmpty()) return Optional.empty();
        var requested = Set.copyOf(threadIds);
        var rows = transactions.execute(status -> candidates(workspaceId, reader, requested));
        if (rows == null || rows.isEmpty()) return Optional.empty();
        var open = ask(
                        workspaceId,
                        rows.values().stream().map(Candidate::reader).collect(Collectors.toSet()))
                .open();
        var authorized = new HashMap<Long, Reader>();
        rows.forEach((id, row) -> {
            if (open.contains(row.reader())) authorized.put(id, row.reader());
        });
        if (authorized.isEmpty()) return Optional.empty();
        return Optional.of(() -> recheck(workspaceId, reader, authorized.keySet(), open));
    }

    @Override
    public Open open(long workspaceId, long reader) {
        if (unanswerable(reader)) return found(workspaceId, reader, Answers.NONE);
        var admitted = transactions.execute(status -> {
            if (!memberships.isActiveMember(workspaceId, reader)) return Set.<Reader>of();
            var links = new HashMap<Long, Optional<Link>>();
            return channels.findByWorkspaceIdAndConsentState(workspaceId, ConsentState.ACTIVE).stream()
                    .map(row -> reader(
                            workspaceId,
                            reader,
                            links,
                            row.getConnectionId(),
                            row.getSlackTeamId(),
                            row.getSlackChannelId(),
                            row.getConsentAnnouncementId(),
                            row.getIngestAfter()))
                    .flatMap(Optional::stream)
                    .collect(Collectors.toSet());
        });
        return found(
                workspaceId,
                reader,
                admitted == null || admitted.isEmpty() ? Answers.NONE : ask(workspaceId, admitted));
    }

    private Open found(long workspaceId, long reader, Answers answers) {
        var addresses = answers.open().stream()
                .map(channel -> channel.address(answers.restricted().contains(channel)))
                .collect(Collectors.toUnmodifiableSet());
        return new Open() {
            @Override
            public Set<Channel> channels() {
                return addresses;
            }

            @Override
            public Set<Long> unanswered() {
                return answers.unanswered();
            }

            @Override
            public Map<Long, Checked> recheck(Collection<Long> threadIds) {
                return threadIds.isEmpty() || answers.open().isEmpty()
                        ? Map.of()
                        : SlackChannelReaders.this.recheck(workspaceId, reader, threadIds, answers.open());
            }
        };
    }

    /** Slack is never asked inside a transaction. */
    private static boolean unanswerable(long reader) {
        return reader <= 0 || TransactionSynchronizationManager.isActualTransactionActive();
    }

    private Map<Long, Checked> recheck(long workspaceId, long reader, Collection<Long> ids, Set<Reader> open) {
        var result = new HashMap<Long, Checked>();
        candidates(workspaceId, reader, ids).forEach((id, current) -> {
            if (open.contains(current.reader()))
                result.put(id, new Checked(current.reader().team(), current.thread()));
        });
        return Map.copyOf(result);
    }

    private record Person(MessageTeam team, IdentityView identity) {}

    private enum Answer {
        PUBLIC,
        /** Open to the reader as a member of a private channel. */
        PRIVATE,
        NO,
        /** Slack did not answer in time, or not with an answer that settles it. It opens nothing. */
        UNKNOWN
    }

    /** @param at when Slack was asked, on the clock of this class */
    private record Kept(Answer answer, long at) {}

    private record KnownAnswers(Map<Reader, Kept> answers) {}

    /**
     * @param restricted those of {@code open} whose answer is {@link Answer#PRIVATE}
     * @param unanswered the connections with a channel whose answer is {@link Answer#UNKNOWN}
     */
    private record Answers(Set<Reader> open, Set<Reader> restricted, Set<Long> unanswered) {
        static final Answers NONE = new Answers(Set.of(), Set.of(), Set.of());
    }

    /**
     * The channels that Slack opens for the reader now. An answer that is late, missing or a failure opens none. One
     * HTTP request keeps an answer for {@link #KEPT} at most, counted from the moment before Slack is asked, and then
     * asks again. If Slack does not answer that question, the channel is unknown and opens nothing. Work outside a
     * request keeps no yes. {@link #refusals} keeps a member list without the reader longer, also for later requests.
     */
    private Answers ask(long workspaceId, Set<Reader> asked) {
        var kept = kept();
        long now = clock.read();
        kept.values().removeIf(answer -> now - answer.at() > KEPT.toNanos());
        askSlack(
                        workspaceId,
                        asked.stream()
                                .filter(reader -> !kept.containsKey(reader) && refusals.getIfPresent(reader) == null)
                                .collect(Collectors.toSet()))
                .forEach((reader, answer) -> kept.put(reader, new Kept(answer, now)));
        var known = new HashMap<Reader, Answer>();
        for (var reader : asked) {
            var answer = kept.get(reader);
            if (answer != null) known.put(reader, answer.answer());
        }
        return new Answers(
                asked.stream()
                        .filter(reader -> known.get(reader) == Answer.PUBLIC || known.get(reader) == Answer.PRIVATE)
                        .collect(Collectors.toUnmodifiableSet()),
                asked.stream()
                        .filter(reader -> known.get(reader) == Answer.PRIVATE)
                        .collect(Collectors.toUnmodifiableSet()),
                asked.stream()
                        .filter(reader -> known.get(reader) == Answer.UNKNOWN)
                        .map(reader -> reader.team().connection().connectionId())
                        .collect(Collectors.toUnmodifiableSet()));
    }

    /** What Slack answered so far. {@link Reader} names the person, the connection's state and the channel's consent. */
    private static Map<Reader, Kept> kept() {
        var request = RequestContextHolder.getRequestAttributes();
        if (request == null) return new HashMap<>();
        if (request.getAttribute(KNOWN, RequestAttributes.SCOPE_REQUEST) instanceof KnownAnswers known)
            return known.answers();
        var known = new KnownAnswers(new ConcurrentHashMap<>());
        request.setAttribute(KNOWN, known, RequestAttributes.SCOPE_REQUEST);
        return known.answers();
    }

    private Map<Reader, Answer> askSlack(long workspaceId, Set<Reader> asked) {
        long end = System.nanoTime() + DEADLINE.toNanos();
        var people =
                asked.stream().collect(Collectors.groupingBy(reader -> new Person(reader.team(), reader.identity())));
        var found = new HashMap<Reader, Answer>();
        people.forEach((person, readers) -> {
            var grant = grant(workspaceId, person.team());
            var standing = grant == null
                    ? Standing.UNAVAILABLE
                    : answers(
                                    List.<Callable<Standing>>of(() -> slack.standing(
                                            grant, person.identity().providerUserKey())),
                                    end)
                            .getFirst()
                            .orElse(Standing.UNAVAILABLE);
            if (grant == null || standing == Standing.UNAVAILABLE) {
                readers.forEach(reader -> found.put(reader, Answer.UNKNOWN));
                return;
            }
            var answers = answers(
                    readers.stream()
                            .<Callable<Answer>>map(reader -> () -> allowed(grant, reader, standing))
                            .toList(),
                    end);
            for (int i = 0; i < readers.size(); i++)
                found.put(readers.get(i), answers.get(i).orElse(Answer.UNKNOWN));
        });
        return found;
    }

    /** The answers in the order of the questions, each empty if it failed or did not come in time. */
    private <T> List<Optional<T>> answers(List<Callable<T>> asked, long end) {
        var running = asked.stream()
                .map(question -> providerQuestionExecutor.submit(question))
                .toList();
        var found = new ArrayList<Optional<T>>();
        try {
            for (var answer : running) {
                try {
                    found.add(Optional.ofNullable(
                            answer.get(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS)));
                } catch (ExecutionException | TimeoutException withheld) {
                    found.add(Optional.empty());
                }
            }
            return found;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return asked.stream().map(question -> Optional.<T>empty()).toList();
        } finally {
            running.forEach(answer -> answer.cancel(true));
        }
    }

    @Override
    public Map<String, SlackMessageDetails> confirm(
            MessageTeam team, String channel, ThreadDiscussion.Discussion discussion) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return Map.of();
        var grant = grant(team.workspaceId(), team);
        if (grant == null) return Map.of();
        var root = discussion.threadTs();
        var turns = discussion.messages();
        if (turns.isEmpty()) return Map.of();
        // Slack returns the opening message with the replies. Start at the first reply on the displayed page.
        String oldest = turns.stream()
                .filter(ThreadDiscussion.Message::reply)
                .findFirst()
                .map(ThreadDiscussion.Message::ts)
                .orElse(root);
        var page = slack.currentPage(
                        grant, channel, root, oldest, turns.getLast().ts())
                .orElse(null);
        if (page == null) return Map.of();
        var confirmed = new HashMap<String, SlackMessageDetails>();
        var seen = new HashSet<String>();
        for (var row : page.messages()) {
            if (row == null || row.getTs() == null || !seen.add(row.getTs())) return Map.of();
            if (row.getBotId() != null || (row.getChannel() != null && !channel.equals(row.getChannel()))) continue;
            if (!root.equals(row.getThreadTs() == null ? row.getTs() : row.getThreadTs())) continue;
            var exact = discussion.messages().stream()
                    .anyMatch(turn -> turn.ts().equals(row.getTs())
                            && turn.author().equals(row.getUser())
                            && turn.text().equals(row.getText())
                            && turn.edited() == (row.getEdited() != null));
            if (!exact) continue;
            var details = SlackMessageDetails.observed(row, team.teamId(), channel, page.scopes());
            confirmed.put(row.getTs(), details == null ? new SlackMessageDetails(Map.of(), Map.of()) : details);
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

    private Answer allowed(MessageGrant grant, Reader candidate, Standing standing) {
        return switch (slack.channelAccess(grant, candidate.channel())) {
            case UNAVAILABLE -> Answer.UNKNOWN;
            case CLOSED -> Answer.NO;
            case PUBLIC -> standing == Standing.MEMBER ? Answer.PUBLIC : isMember(grant, candidate, Answer.PUBLIC);
            case PRIVATE -> isMember(grant, candidate, Answer.PRIVATE);
        };
    }

    private record Candidate(Reader reader, SlackThreadRepository.SettledCandidateRow thread) {}

    private record Link(MessageTeam team, IdentityView identity) {}

    private Map<Long, Candidate> candidates(long workspaceId, long account, Collection<Long> ids) {
        if (!memberships.isActiveMember(workspaceId, account)) return Map.of();
        var links = new HashMap<Long, Optional<Link>>();
        var candidates = new HashMap<Long, Candidate>();
        for (var thread : threads.findConsentedCandidates(workspaceId, ids)) {
            if (thread.getWorkspaceId() != workspaceId || !ids.contains(thread.getThreadId())) continue;
            // Until the channel was told that its readers can read here, only a person who wrote in the thread can.
            if (thread.getReadersNoticeAt() == null
                    && Arrays.stream(thread.getParticipantAccountIds()).noneMatch(id -> id == account)) continue;
            reader(
                            workspaceId,
                            account,
                            links,
                            thread.getConnectionId(),
                            thread.getSlackTeamId(),
                            thread.getSlackChannelId(),
                            thread.getConsentId(),
                            thread.getIngestAfter())
                    .ifPresent(reader -> candidates.put(thread.getThreadId(), new Candidate(reader, thread)));
        }
        return candidates;
    }

    /** What the stored rows must still say about a reader and a channel, before and after Slack answers. */
    private Optional<Reader> reader(
            long workspaceId,
            long account,
            Map<Long, Optional<Link>> links,
            @Nullable Long source,
            String teamId,
            String channelId,
            @Nullable UUID consentId,
            @Nullable Instant ingestAfter) {
        if (source == null || consentId == null || ingestAfter == null || channelId.isBlank()) return Optional.empty();
        return links.computeIfAbsent(
                        source,
                        id -> teams.findUse(workspaceId, id)
                                .allowed()
                                .filter(team -> team.workspaceId() == workspaceId
                                        && !team.teamId().isBlank()
                                        && team.connection().connectionId() == id)
                                .flatMap(team -> Optional.ofNullable(link(account, team))
                                        .map(identity -> new Link(team, identity))))
                .filter(linked -> linked.team().teamId().equals(teamId))
                .map(linked -> new Reader(linked.team(), channelId, linked.identity(), consentId, ingestAfter));
    }

    private @Nullable IdentityView link(long account, MessageTeam team) {
        var provider = providers.findServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL);
        if (provider.isEmpty()) return null;
        var links = identities.activeLinksForAccount(account).stream()
                .filter(row ->
                        provider.get().equals(row.serverId()) && team.teamId().equals(row.providerTeamId()))
                .toList();
        if (links.size() != 1) return null;
        var identity = links.getFirst();
        String subject = identity.providerUserKey();
        if (subject.isBlank()
                || identities
                        .resolveActiveAccountId(identity.serverId(), subject, team.teamId())
                        .filter(id -> id == account)
                        .isEmpty()
                || !consent.ingestionAllowed(team.workspaceId(), team.teamId(), subject)) return null;
        return identity;
    }

    private Answer isMember(MessageGrant grant, Reader candidate, Answer open) {
        var cursors = new HashSet<String>();
        String cursor = null;
        try {
            for (int page = 0; page < MAX_PAGES; page++) {
                var response = slack.memberPageOnce(grant, candidate.channel(), cursor, PAGE_SIZE);
                if (response.members().contains(candidate.identity().providerUserKey())) return open;
                cursor = response.nextCursor();
                if (cursor == null) {
                    refusals.put(candidate, true);
                    return Answer.NO;
                }
                if (!cursors.add(cursor)) return Answer.UNKNOWN;
            }
            return Answer.UNKNOWN;
        } catch (SlackSendException | CredentialUnreadableException | MissingCredentialKeyException unavailable) {
            return Answer.UNKNOWN;
        }
    }
}
