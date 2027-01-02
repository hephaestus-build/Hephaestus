package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackDiscussion implements ThreadDiscussion {
    private static final int PART = 50;

    private final ChannelReaders readers;
    private final MessageTeams teams;
    private final SlackThreadRepository threads;
    private final SlackMessageRepository messages;
    private final SlackThreadRows rows;
    private final ThreadItemSource source;
    private final SlackThreadProjector projector;
    private final GitProviderRegistry providers;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionOperations transactions;
    private final ShownAuthors authors;

    private record Grant(
            MessageTeam team,
            SlackThreadRepository.SettledCandidateRow thread,
            String dependency,
            ObjectNode payload) {}

    private <T> Optional<T> admitted(
            SourceOperations.Access access,
            ItemRef item,
            @Nullable String revision,
            Function<Grant, Optional<T>> read) {
        if (!access.isForItsPerson()
                || access.workspaceId() != item.workspaceId()
                || (revision != null && revision.isBlank())) return Optional.empty();
        var purpose = switch (access.ownerKind()) {
            case "case" -> SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW;
            default -> SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        };
        return admitted(access.accountId(), item, purpose, revision, true, read);
    }

    @Override
    public boolean supports(ItemRef item) {
        return item.connectionId() != null && source.supports(item);
    }

    /** A part of a thread. {@code earlier} is the time before which there are older messages; null at the start. */
    record Part(
            MessageTeam team,
            String channel,
            Discussion discussion,
            @Nullable String earlier) {}

    @Override
    public Optional<Discussion> current(long workspaceId, long accountId, ItemRef item) {
        if (item.workspaceId() != workspaceId) return Optional.empty();
        return part(accountId, item, null)
                .map(part -> new Discussion(
                        part.discussion().threadTs(),
                        part.discussion().messages(),
                        part.discussion().partial() || part.earlier() != null));
    }

    /**
     * The newest messages of a thread, oldest first, or those before {@code before}. The newest part starts with the
     * opening message, also if the messages between them are in an earlier part. {@link Discussion#partial} says that a
     * message of the thread is known to be missing here.
     */
    Optional<Part> part(long accountId, ItemRef item, @Nullable String before) {
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var page = admitted(accountId, item, purpose, null, false, grant -> page(grant, before))
                .orElse(null);
        if (page == null) return Optional.empty();
        var discussion = page.part().discussion();
        boolean older = needsConfirmation(discussion);
        if (!older && page.details().isEmpty()) return Optional.of(page.part());
        var verified = readers.confirm(page.part().team(), page.part().channel(), discussion);
        if (older && discussion.messages().stream().anyMatch(turn -> !verified.containsKey(turn.ts())))
            return Optional.empty();
        var at = clock.instant();
        // Another reader or an event may have changed a message or the selection during the network call.
        return admitted(accountId, item, purpose, null, false, grant -> page(grant, before))
                .filter(after -> page.dependency().equals(after.dependency()))
                .filter(after -> !older || discussion.equals(after.part().discussion()))
                .map(after -> {
                    var shown = new ArrayList<Message>();
                    int remainingFiles = 20;
                    for (var message : after.part().discussion().messages()) {
                        var details = verified.get(message.ts());
                        if (details == null
                                || !details.equals(after.details().get(message.ts()))
                                || !discussion.messages().contains(message)) {
                            shown.add(message);
                            continue;
                        }
                        var files = details.files().entrySet().stream()
                                .sorted(Map.Entry.comparingByKey())
                                .limit(remainingFiles)
                                .map(row -> new Attachment(
                                        row.getValue().type(),
                                        row.getValue().bytes(),
                                        row.getValue().name()))
                                .toList();
                        remainingFiles -= files.size();
                        var facts = files.isEmpty() && details.reactions().isEmpty()
                                ? null
                                : new Details(at, details.reactions(), files);
                        shown.add(new Message(
                                message.ts(),
                                message.sentAt(),
                                message.reply(),
                                message.edited(),
                                message.author(),
                                message.text(),
                                facts,
                                message.authorName(),
                                message.url()));
                    }
                    var current = after.part();
                    return new Part(
                            current.team(),
                            current.channel(),
                            new Discussion(
                                    current.discussion().threadTs(),
                                    shown,
                                    current.discussion().partial()),
                            current.earlier());
                });
    }

    private record Page(String dependency, Part part, Map<String, SlackMessageDetails> details) {}

    private Optional<Page> page(Grant grant, @Nullable String before) {
        var team = grant.team();
        long workspaceId = team.workspaceId();
        long connection = team.connection().connectionId();
        String channel = grant.thread().getSlackChannelId();
        String root = grant.thread().getSlackThreadTs();
        String end = before == null
                ? SlackTs.ofInstant(
                        clock.instant().truncatedTo(ChronoUnit.MICROS).plus(1, ChronoUnit.MICROS))
                : before;
        var newest = rows.messages(
                workspaceId, connection, team.teamId(), new SlackThreadRows.Part(channel, root, end, PART + 1));
        var chosen = new ArrayList<>(newest.subList(0, Math.min(PART, newest.size())));
        if (chosen.isEmpty()) return Optional.empty();
        String earlier = newest.size() > PART ? chosen.getLast().getStamp() : null;
        if (earlier != null && before == null) {
            String next = SlackTs.ofInstant(
                    Objects.requireNonNull(SlackTs.toInstant(root)).plus(1, ChronoUnit.MICROS));
            chosen.addAll(rows.messages(
                    workspaceId, connection, team.teamId(), new SlackThreadRows.Part(channel, root, next, 1)));
        }
        var details = new HashMap<String, SlackMessageDetails>();
        var messages = new ArrayList<Message>();
        for (var row : chosen.reversed()) {
            var sentAt = SlackTs.toInstant(row.getStamp());
            if (sentAt == null) continue;
            messages.add(new Message(
                    row.getStamp(),
                    sentAt,
                    !root.equals(row.getStamp()),
                    row.getEdited(),
                    row.getAuthor(),
                    row.getText(),
                    null,
                    row.getAuthorName(),
                    SlackLinks.message(team, channel, root, row.getStamp())));
            var stored = row.getDetails();
            if (stored != null) details.put(row.getStamp(), json.readValue(stored, SlackMessageDetails.class));
        }
        if (messages.isEmpty()) return Optional.empty();
        boolean incomplete = threads.isAtOrBeforeHistoryGap(workspaceId, team.teamId(), channel, root)
                || threads.missesAReply(workspaceId, grant.thread().getThreadId())
                || this.messages.countLiveTurns(workspaceId, team.teamId(), channel, root)
                        != this.messages.countReadableTurns(workspaceId, team.teamId(), channel, root)
                || (before == null && messages.getFirst().reply());
        return Optional.of(new Page(
                grant.dependency(),
                new Part(team, channel, new Discussion(root, messages, incomplete), earlier),
                Map.copyOf(details)));
    }

    private <T> Optional<T> admitted(
            long reader,
            ItemRef item,
            SourceUsePurpose purpose,
            @Nullable String revision,
            boolean evidence,
            Function<Grant, Optional<T>> read) {
        Long id = threads.threadId(item);
        Long connection = item.connectionId();
        long ws = item.workspaceId();
        if (reader <= 0 || connection == null || id == null || !supports(item)) return Optional.empty();
        var live = readers.check(ws, reader, id).orElse(null);
        if (live == null) return Optional.empty();
        return Optional.ofNullable(transactions.execute(status -> {
            var team = teams.findUse(ws, connection).allowed().orElse(null);
            var thread = threads.findConsentedCandidateRow(ws, id).orElse(null);
            if (team == null
                    || thread == null
                    || !connection.equals(thread.getConnectionId())
                    || !team.teamId().equals(thread.getSlackTeamId())
                    || !live.permits(reader, team, thread.getSlackChannelId())) return null;
            var epoch = thread.getConsentId();
            var floor = thread.getIngestAfter();
            if (epoch == null
                    || floor == null
                    || !source.permits(item, purpose)
                    || (evidence
                            && !messages.fitsEvidenceWindow(
                                    ws, team.teamId(), thread.getSlackChannelId(), thread.getSlackThreadTs()))
                    || !threads.whole(ws, connection, team.teamId(), List.of(id))
                            .contains(id)) return null;
            var token = team.connection();
            String key = new CanonicalDigest()
                    .add("slack.discussion")
                    .add(Long.toString(ws))
                    .add(connection.toString())
                    .add(Long.toString(token.lifecycleGeneration()))
                    .add(Long.toString(token.credentialGeneration()))
                    .add(team.teamId())
                    .add(thread.getSlackChannelId())
                    .add(epoch.toString())
                    .add(floor.toString())
                    .add(id.toString())
                    .add(thread.getSlackThreadTs())
                    .add(revision == null ? "current" : revision)
                    .add(Long.toString(reader))
                    .hex();
            var payload = evidence
                    ? projector.threadPayload(ws, team.teamId(), thread.getSlackChannelId(), thread.getSlackThreadTs())
                    : json.createObjectNode();
            if (revision != null
                    && !ThreadEvents.version(json.writeValueAsBytes(payload), thread.getLastTs())
                            .value()
                            .equals(revision)) return null;
            var result = read.apply(new Grant(team, thread, key, payload));
            return live.permits(reader, team, thread.getSlackChannelId()) ? result.orElse(null) : null;
        }));
    }

    @Override
    public Optional<SourceOperationManifest.Proof> authorize(
            SourceOperations.Access access, ItemRef item, String revision) {
        var expires = clock.instant().plusSeconds(60);
        return admitted(access, item, revision, grant -> {
            var dependencies = new TreeSet<String>();
            var accounts = new TreeSet<Long>();
            accounts.add(access.accountId());
            dependencies.add(grant.dependency());
            var team = grant.team().teamId();
            long workspaceId = item.workspaceId();
            var provider = providers.findServerId("SLACK", "https://slack.com");
            for (var turn : grant.payload().path("messages")) {
                var ts = turn.path("ts").asString("");
                var author = turn.path("author").asString("");
                if (ts.isBlank()
                        || author.isBlank()
                        || turn.path("text").asString("").isBlank()) continue;
                dependencies.add(SlackDependencies.message(
                        workspaceId, team, grant.thread().getSlackChannelId(), ts));
                dependencies.add(SlackDependencies.author(workspaceId, team, author));
                provider.ifPresent(
                        slack -> dependencies.add(SourceDependencies.writer(new PersonIdentity(slack, author, team))));
                long account = turn.path("accountId").asLong(0);
                if (account > 0) {
                    accounts.add(account);
                    dependencies.add(SlackDependencies.account(workspaceId, team, account));
                }
            }
            if (dependencies.size() == 1 || !clock.instant().isBefore(expires)) return Optional.empty();
            return Optional.of(
                    new SourceOperationManifest.Proof(expires, List.copyOf(dependencies), List.copyOf(accounts)));
        });
    }

    @Override
    public Optional<SourceOperationManifest.Standing> standing(SourceOperations.Access access, ItemRef item) {
        var expires = clock.instant().plusSeconds(60);
        return admitted(access, item, null, grant -> {
            var thread = grant.thread();
            var key = new CanonicalDigest()
                    .add("slack.standing")
                    .add(Long.toString(grant.team().connection().lifecycleGeneration()))
                    .add(grant.team().teamId())
                    .add(thread.getSlackChannelId())
                    .add(String.valueOf(thread.getConsentId()))
                    .add(String.valueOf(thread.getIngestAfter()))
                    .add(thread.getSlackThreadTs())
                    .hex();
            return Optional.of(new SourceOperationManifest.Standing(expires, key));
        });
    }

    @Override
    public Optional<Discussion> open(SourceOperations.Access access, ItemSnapshot pinned) {
        var page = pinnedPage(access, pinned).orElse(null);
        if (page == null) return Optional.empty();
        var discussion = page.part().discussion();
        if (!needsConfirmation(discussion)) return Optional.of(discussion);
        var verified = readers.confirm(page.part().team(), page.part().channel(), discussion);
        if (discussion.messages().stream().anyMatch(turn -> !verified.containsKey(turn.ts()))) return Optional.empty();
        return pinnedPage(access, pinned)
                .filter(page::equals)
                .map(after -> after.part().discussion());
    }

    private boolean needsConfirmation(Discussion discussion) {
        return !SlackTs.isAfter(discussion.threadTs(), clock.instant().minus(SlackHistory.VISIBLE_HISTORY));
    }

    private Optional<Page> pinnedPage(SourceOperations.Access access, ItemSnapshot pinned) {
        return admitted(access, pinned.item(), pinned.version().value(), grant -> {
            if (!grant.team().ref().equals(pinned.integration())) return Optional.empty();
            return discussion(grant, 100)
                    .map(discussion -> new Page(
                            grant.dependency(),
                            new Part(grant.team(), grant.thread().getSlackChannelId(), discussion, null),
                            Map.of()));
        });
    }

    private Optional<Discussion> discussion(Grant grant, int limit) {
        var thread = grant.thread();
        String root = thread.getSlackThreadTs();
        var payload = grant.payload();
        var names = authors.names(thread.getWorkspaceId(), grant.team().teamId(), payload.path("messages"));
        var admitted = new ArrayList<Message>();
        boolean partial = payload.path("truncated").asBoolean(true);
        for (var turn : payload.path("messages")) {
            if (admitted.size() >= limit) {
                partial = true;
                break;
            }
            String ts = turn.path("ts").asString("");
            var sentAt = SlackTs.toInstant(ts);
            String author = turn.path("author").asString("");
            String text = turn.path("text").asString("");
            if (sentAt == null
                    || !SlackTs.ofInstant(sentAt).equals(ts)
                    || ts.compareTo(root) < 0
                    || sentAt.isAfter(clock.instant())
                    || author.isBlank()
                    || text.isBlank()) {
                partial = true;
                continue;
            }
            admitted.add(new Message(
                    ts,
                    sentAt,
                    !root.equals(ts),
                    turn.path("edited").asBoolean(false),
                    author,
                    text,
                    null,
                    names.get(author),
                    SlackLinks.message(grant.team(), thread.getSlackChannelId(), root, ts)));
        }
        if (admitted.isEmpty()) return Optional.empty();
        return Optional.of(
                new Discussion(root, admitted, partial || admitted.getFirst().reply()));
    }

    @Override
    public List<SourceOperations.Section> read(SourceOperations.Access access, ItemSnapshot pinned) {
        var discussion = open(access, pinned).orElse(null);
        var connection = pinned.integration();
        // Without the provider nobody could find these words again to erase them.
        var provider = providers.findServerId("SLACK", "https://slack.com");
        if (discussion == null || connection == null || provider.isEmpty()) return List.of();
        String revision = pinned.version().value();
        var entries = discussion.messages().stream()
                .map(message -> {
                    String occurrence = new CanonicalDigest()
                            .add("slack.message")
                            .add(Long.toString(pinned.item().workspaceId()))
                            .add(Long.toString(pinned.item().itemId()))
                            .add(message.ts())
                            .hex();
                    return new SourceOperations.Entry(
                            occurrence,
                            revision,
                            "item/messages/" + message.ts() + ".txt",
                            message.text(),
                            message.author(),
                            null,
                            null,
                            List.of(),
                            ThreadItemDescriptor.RECORD_SOURCE,
                            null,
                            List.of(new PersonIdentity(
                                    provider.get(), message.author(), connection.providerAccountId())));
                })
                .toList();
        return List.of(new SourceOperations.Section(
                "discussion",
                discussion.partial() ? "partial" : "complete",
                entries,
                discussion.partial() ? List.of(ThreadItemDescriptor.THREAD_NOT_STORED_WHOLE) : List.of()));
    }
}
