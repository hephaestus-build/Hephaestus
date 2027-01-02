package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.item.ChannelReaders;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Cursor;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackActivityRepository.Window;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows.Author;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows.Match;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRows.Row;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackInsightsDTO.SlackChannelSummaryDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadDTO.SlackFileDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadDTO.SlackMessageDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadDTO.SlackMessageExtrasDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackThreadDTO.SlackThreadRowDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService.Opening;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO.WorkCountBeforeDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.util.UriUtils;

/** The threads of the workspace's Slack channels, as far as {@link ChannelReaders} opens them to one reader. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackThreads {
    private final ChannelReaders readers;
    private final SlackChannels readable;
    private final MessageTeams teams;
    private final SlackMonitoredChannelRepository channels;
    private final SlackThreadRepository threads;
    private final SlackThreadRows rows;
    private final ThreadReferences references;
    private final SlackDiscussion discussion;
    private final PeopleService people;
    private final TransactionOperations transactions;
    private final Clock clock;

    /**
     * Which threads. An absent part narrows nothing, and several channels or people widen the answer. A thread matches
     * if one message fits {@code person}, {@code from}, {@code to} and {@code q} together.
     *
     * @param channel ids of channels
     * @param person who wrote the message: keys of people, or {@code me}
     * @param from the first UTC day of the message
     * @param to the UTC day after the last one
     * @param answered whether the thread has a reply; a thread of which this is not known matches neither value
     * @param q part of the text of the message
     */
    public record Filter(
            @Nullable List<String> channel,
            @Nullable List<String> person,

            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate from,

            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate to,

            @Nullable Boolean answered,
            @Nullable String q) {
        private static final Set<String> SEVERAL = Set.of("channel", "person");
        private static final Set<String> ONE = Set.of("from", "to", "answered", "q");

        /**
         * Refuses what the fields cannot tell from an absent filter, because such a list would be wider than its number.
         *
         * @param beside the keys of the request that are not part of the question, such as the cursor
         */
        static void check(Map<String, List<String>> parameters, Set<String> beside) {
            parameters.forEach((key, given) -> {
                if (!SEVERAL.contains(key) && !ONE.contains(key) && !beside.contains(key))
                    throw new InvalidInputException("Threads have no such filter. Check the address.");
                if (given.isEmpty()
                        || given.stream().anyMatch(String::isBlank)
                        || (given.size() > 1 && !SEVERAL.contains(key)))
                    throw new InvalidInputException(
                            "Give " + key + (SEVERAL.contains(key) ? " a value." : " one value."));
            });
        }

        Filter in(String channelId) {
            return new Filter(List.of(channelId), person, from, to, answered, q);
        }

        Filter in(LocalDate first, LocalDate end) {
            return new Filter(channel, person, first, end, answered, q);
        }

        Filter unanswered() {
            return new Filter(channel, person, from, to, false, q);
        }

        /** The same question as text for the list, with sorted keys and values. */
        String query() {
            var parts = new ArrayList<String>();
            if (answered != null) parts.add("answered=" + answered);
            several(parts, "channel", channel);
            if (from != null) parts.add("from=" + from);
            several(parts, "person", person);
            if (q != null) parts.add("q=" + UriUtils.encode(q, StandardCharsets.UTF_8));
            if (to != null) parts.add("to=" + to);
            return String.join("&", parts);
        }

        private static void several(List<String> parts, String key, @Nullable List<String> values) {
            if (values != null)
                values.stream()
                        .distinct()
                        .sorted()
                        .forEach(value -> parts.add(key + "=" + UriUtils.encode(value, StandardCharsets.UTF_8)));
        }
    }

    /** One thread that the reader's proof covered when it was selected. */
    private record Found(MessageTeam team, Row row, SlackMonitoredChannel channel) {
        ItemRef item() {
            return new ItemRef(
                    team.workspaceId(),
                    row.getItemId(),
                    ThreadEvents.THREAD,
                    team.connection().connectionId());
        }
    }

    @Transactional(propagation = Propagation.NEVER)
    public CursorPageDTO<SlackThreadRowDTO> list(
            long workspaceId, long accountId, Filter filter, @Nullable String cursor, int size) {
        if (size < 1 || size > 50) throw new InvalidInputException("Choose a page size from 1 to 50.");
        var after = TimeIdCursor.decode(cursor);
        var match = match(workspaceId, accountId, filter);
        // One question to Slack for the whole page. A channel that it does not open never reaches a query.
        var open = readers.open(workspaceId, accountId);
        var chosen = chosen(workspaceId, accountId, filter, open);
        if (match == null || chosen.isEmpty()) return CursorPageDTO.empty();
        String end = end();
        var start = after == null ? new Cursor(end, 0) : new Cursor(SlackTs.ofInstant(after.at()), after.id());
        var found = new ArrayList<Found>();
        chosen.stream()
                .collect(Collectors.groupingBy(channel -> Objects.requireNonNull(channel.getConnectionId())))
                .forEach((connection, inside) -> teams.findUse(workspaceId, connection)
                        .allowed()
                        .filter(team -> !team.teamId().isBlank())
                        .ifPresent(team -> found.addAll(
                                find(team, window(accountId, inside, end), match, inside, start, size + 1, open))));
        found.sort(Comparator.comparing((Found thread) -> thread.row().getLatest())
                .thenComparingLong(thread -> thread.row().getItemId())
                .reversed());
        var page = found.subList(0, Math.min(size, found.size()));
        var last = page.isEmpty() ? null : page.getLast().row();
        return new CursorPageDTO<>(
                shown(accountId, page, end, open).stream()
                        .map(SlackThreads::row)
                        .toList(),
                last == null || found.size() <= size
                        ? null
                        : new TimeIdCursor(time(last.getLatest()), last.getItemId()).encode());
    }

    /**
     * The numbers of the threads that {@link #list} gives for the same filter, also by channel. With a first and a last
     * day, each number of threads has the one of the period of equal length before.
     */
    @Transactional(propagation = Propagation.NEVER)
    public SlackInsightsDTO insights(long workspaceId, long accountId, Filter filter) {
        var match = match(workspaceId, accountId, filter);
        // One question to Slack for all numbers. A channel that it does not open never reaches a query.
        var open = readers.open(workspaceId, accountId);
        var chosen = chosen(workspaceId, accountId, filter, open);
        String end = end();
        var now = all(workspaceId, accountId, chosen, match, end, open);
        var from = filter.from();
        var to = filter.to();
        Filter earlier = null;
        List<Shown> before = List.of();
        if (match != null && from != null && to != null) {
            var first = from.minusDays(ChronoUnit.DAYS.between(from, to));
            earlier = filter.in(first.isBefore(LocalDate.EPOCH) ? LocalDate.EPOCH : first, from);
            before = all(
                    workspaceId,
                    accountId,
                    chosen,
                    new Match(
                            stamp(earlier.from(), LocalDate.EPOCH),
                            stamp(from, LAST_DAY),
                            match.people(),
                            match.words(),
                            match.answered()),
                    end,
                    open);
        }
        var asked = earlier;
        var earlierByChannel = before.stream()
                .collect(Collectors.groupingBy(shown -> shown.thread().channel()));
        var channels =
                now.stream()
                        .collect(Collectors.groupingBy(shown -> shown.thread().channel()))
                        .entrySet()
                        .stream()
                        .sorted(Map.Entry.comparingByKey(Comparator.comparing(
                                        (SlackMonitoredChannel channel) -> Objects.requireNonNullElse(
                                                channel.getChannelName(), channel.getSlackChannelId()),
                                        String.CASE_INSENSITIVE_ORDER)
                                .thenComparing(SlackMonitoredChannel::getId)))
                        .map(entry -> {
                            String id = entry.getKey().getId().toString();
                            var inside = entry.getValue();
                            var earlierInside = earlierByChannel.getOrDefault(entry.getKey(), List.of());
                            return new SlackChannelSummaryDTO(
                                    id,
                                    count(inside, earlierInside, filter.in(id), asked == null ? null : asked.in(id)),
                                    unanswered(
                                            inside, earlierInside, filter.in(id), asked == null ? null : asked.in(id)),
                                    messages(inside),
                                    inside.stream()
                                            .map(shown ->
                                                    time(shown.thread().row().getLatest()))
                                            .max(Comparator.naturalOrder())
                                            .orElseThrow());
                        })
                        .toList();
        return new SlackInsightsDTO(
                count(now, before, filter, asked),
                unanswered(now, before, filter, asked),
                messages(now),
                clock.instant(),
                open.unanswered().isEmpty(),
                channels);
    }

    private static WorkCountDTO count(List<Shown> now, List<Shown> before, Filter filter, @Nullable Filter earlier) {
        return new WorkCountDTO(
                now.size(),
                filter.query(),
                earlier == null ? null : new WorkCountBeforeDTO(before.size(), earlier.query()));
    }

    /** Null if the filter asks for threads with a reply. A thread of which this is not known is not counted. */
    private static @Nullable WorkCountDTO unanswered(
            List<Shown> now, List<Shown> before, Filter filter, @Nullable Filter earlier) {
        if (Boolean.TRUE.equals(filter.answered())) return null;
        return count(
                now.stream().filter(Shown::unanswered).toList(),
                before.stream().filter(Shown::unanswered).toList(),
                filter.unanswered(),
                earlier == null ? null : earlier.unanswered());
    }

    private static int messages(List<Shown> threads) {
        return threads.stream()
                .flatMap(shown -> shown.wrote().stream())
                .mapToInt(Author::getMessages)
                .sum();
    }

    /** The newest messages of an opened thread, or those before a {@link #position}. */
    @Transactional(propagation = Propagation.NEVER)
    public Optional<SlackThreadDTO> thread(Opening root, @Nullable String before) {
        var part = discussion.part(root.accountId(), root.item(), before).orElse(null);
        if (part == null) return Optional.empty();
        var channel = channels.findByWorkspaceIdAndSlackChannelId(root.item().workspaceId(), part.channel())
                .orElse(null);
        if (channel == null) return Optional.empty();
        var origin = root.reference().origin();
        return Optional.of(new SlackThreadDTO(
                channel.getId().toString(),
                part.discussion().messages().stream()
                        .map(message -> message(origin, message))
                        .toList(),
                part.earlier(),
                part.discussion().partial()));
    }

    /** Slack's time of a message, as a page of messages hands it out. */
    static String position(String cursor) {
        if (!cursor.matches("[0-9]{10}[.][0-9]{6}"))
            throw new InvalidInputException("The cursor is not valid. Reload the thread and try again.");
        return cursor;
    }

    /** The channels of the filter among those that the reader can read. A channel that is not one of them is not found. */
    private List<SlackMonitoredChannel> chosen(
            long workspaceId, long accountId, Filter filter, ChannelReaders.Open open) {
        var chosen = readable.of(workspaceId, accountId, open).stream()
                .map(SlackChannels.OpenChannel::channel)
                .collect(Collectors.toCollection(ArrayList::new));
        var asked = filter.channel();
        if (asked != null) {
            for (var id : asked)
                if (chosen.stream()
                        .noneMatch(channel -> channel.getId().toString().equals(id)))
                    throw new EntityNotFoundException("Channel", id);
            chosen.removeIf(channel -> !asked.contains(channel.getId().toString()));
        }
        return chosen;
    }

    /** The Slack time after now. */
    private String end() {
        return SlackTs.ofInstant(clock.instant().truncatedTo(ChronoUnit.MICROS).plus(1, ChronoUnit.MICROS));
    }

    /** Every thread that the list would give, page after page. */
    private List<Shown> all(
            long workspaceId,
            long accountId,
            List<SlackMonitoredChannel> chosen,
            @Nullable Match match,
            String end,
            ChannelReaders.Open open) {
        if (match == null || chosen.isEmpty()) return List.of();
        var found = new ArrayList<Found>();
        chosen.stream()
                .collect(Collectors.groupingBy(channel -> Objects.requireNonNull(channel.getConnectionId())))
                .forEach((connection, inside) -> teams.findUse(workspaceId, connection)
                        .allowed()
                        .filter(team -> !team.teamId().isBlank())
                        .ifPresent(team -> found.addAll(find(
                                team,
                                window(accountId, inside, end),
                                match,
                                inside,
                                new Cursor(end, 0),
                                Integer.MAX_VALUE,
                                open))));
        var shown = new ArrayList<Shown>();
        for (int first = 0; first < found.size(); first += SlackThreadRows.BATCH)
            shown.addAll(shown(
                    accountId, found.subList(first, Math.min(first + SlackThreadRows.BATCH, found.size())), end, open));
        return shown;
    }

    /** Null if nothing can match, because none of the people is a member. Only a member can link a Slack account. */
    private @Nullable Match match(long workspaceId, long accountId, Filter filter) {
        var from = filter.from();
        var to = filter.to();
        if (Stream.of(Optional.ofNullable(from), Optional.ofNullable(to))
                .flatMap(Optional::stream)
                .anyMatch(day -> day.getYear() < 1970 || day.getYear() > 9999))
            throw new InvalidInputException("Choose a day from 1970 on, such as 2026-12-28.");
        if (from != null && to != null && !from.isBefore(to))
            throw new InvalidInputException("Choose an end that is after the start.");
        var authors = new ArrayList<Long>();
        if (filter.person() != null) {
            for (var key : filter.person()) {
                if (people.accounts(workspaceId, accountId, key).isEmpty())
                    throw new EntityNotFoundException("Person", key);
                if (key.equals("me")) authors.add(accountId);
                else if (key.startsWith(MEMBER)) authors.add(Long.valueOf(key.substring(MEMBER.length())));
            }
            if (authors.isEmpty()) return null;
        }
        return new Match(
                stamp(from, LocalDate.EPOCH),
                stamp(to, LAST_DAY),
                authors,
                filter.q() == null ? "" : filter.q().strip(),
                filter.answered() == null ? "" : filter.answered().toString());
    }

    /** How the key of a member starts, before the account. */
    private static final String MEMBER = "member.";

    // Slack's time has ten digits for the seconds, which end in the year 2286.
    private static final LocalDate LAST_DAY = LocalDate.of(2286, 1, 1);

    private static String stamp(@Nullable LocalDate day, LocalDate otherwise) {
        var chosen = day == null || day.isAfter(LAST_DAY) ? otherwise : day;
        return SlackTs.ofInstant(chosen.atStartOfDay(ZoneOffset.UTC).toInstant());
    }

    private static Window window(long accountId, List<SlackMonitoredChannel> channels, String end) {
        return new Window(
                accountId,
                channels.stream().map(SlackMonitoredChannel::getSlackChannelId).toList(),
                SlackTs.ofInstant(Instant.EPOCH),
                end,
                false,
                false,
                List.of());
    }

    private List<Found> find(
            MessageTeam team,
            Window window,
            Match match,
            List<SlackMonitoredChannel> inside,
            Cursor start,
            int limit,
            ChannelReaders.Open open) {
        var byChannel =
                inside.stream().collect(Collectors.toMap(SlackMonitoredChannel::getSlackChannelId, channel -> channel));
        long connection = team.connection().connectionId();
        var found = new ArrayList<Found>();
        var cursor = start;
        while (true) {
            var before = cursor;
            var page = Objects.requireNonNull(transactions.execute(status -> {
                var candidates = rows.page(team.workspaceId(), connection, team.teamId(), window, match, before);
                var ids = candidates.stream().map(Row::getThreadId).toList();
                var checked = open.recheck(ids);
                var whole = ids.isEmpty()
                        ? Set.<Long>of()
                        : Set.copyOf(threads.whole(team.workspaceId(), connection, team.teamId(), ids));
                candidates.stream()
                        .filter(row -> whole.contains(row.getThreadId()))
                        .filter(row -> {
                            var grant = checked.get(row.getThreadId());
                            return grant != null && team.equals(grant.team());
                        })
                        .forEach(row -> found.add(
                                new Found(team, row, Objects.requireNonNull(byChannel.get(row.getChannel())))));
                return candidates;
            }));
            if (found.size() >= limit) return found.subList(0, limit);
            if (page.size() < SlackThreadRows.BATCH) return found;
            cursor = new Cursor(page.getLast().getLatest(), page.getLast().getItemId());
        }
    }

    /** A thread that passed the last check, with the people who wrote what the reader can read of it. */
    private record Shown(Found thread, List<Author> wrote, Visible reference) {
        boolean unanswered() {
            return Boolean.FALSE.equals(thread.row().getAnswered());
        }
    }

    private List<Shown> shown(long accountId, List<Found> page, String end, ChannelReaders.Open open) {
        if (page.isEmpty()) return List.of();
        long workspaceId = page.getFirst().team().workspaceId();
        var authors = new HashMap<Long, List<Author>>();
        page.stream()
                .collect(Collectors.groupingBy(Found::team))
                .forEach((team, found) -> authors.putAll(rows
                        .authors(
                                workspaceId,
                                team.connection().connectionId(),
                                team.teamId(),
                                window(
                                        accountId,
                                        found.stream()
                                                .map(Found::channel)
                                                .distinct()
                                                .toList(),
                                        end),
                                found.stream()
                                        .map(thread -> thread.row().getItemId())
                                        .toList())
                        .stream()
                        .collect(Collectors.groupingBy(Author::getItemId))));
        // The last check. It drops a thread that closed while the page was read.
        var ids = page.stream().map(thread -> thread.row().getThreadId()).toList();
        var shown =
                references.admitted(workspaceId, page.stream().map(Found::item).toList(), () -> open.recheck(ids));
        return page.stream()
                .flatMap(thread -> {
                    var wrote = authors.getOrDefault(thread.row().getItemId(), List.of());
                    var preview = shown.get(thread.row().getItemId());
                    return !wrote.isEmpty() && preview != null && preview.reference() instanceof Visible visible
                            ? Stream.of(new Shown(thread, wrote, visible))
                            : Stream.<Shown>empty();
                })
                .toList();
    }

    private static SlackThreadRowDTO row(Shown shown) {
        var thread = shown.thread();
        var wrote = shown.wrote();
        var reference = shown.reference();
        var origin = reference.origin();
        String root = thread.row().getRoot();
        var opening =
                wrote.stream().filter(author -> author.getFirst().equals(root)).findFirst();
        var newest = wrote.stream().max(Comparator.comparing(Author::getLast)).orElseThrow();
        return new SlackThreadRowDTO(
                Long.toString(thread.row().getItemId()),
                reference,
                thread.channel().getId().toString(),
                opening.map(author -> person(origin, author.getSubject(), author.getName()))
                        .orElse(null),
                time(root),
                wrote.stream().mapToInt(Author::getMessages).sum() - (opening.isPresent() ? 1 : 0),
                wrote.stream()
                        .map(author -> person(origin, author.getSubject(), author.getName()))
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList(),
                time(newest.getLast()),
                newest.getLast().equals(root) ? null : person(origin, newest.getSubject(), newest.getName()),
                thread.row().getAnswered());
    }

    private static SlackMessageDTO message(ProviderReference.Origin origin, ThreadDiscussion.Message message) {
        var details = message.details();
        return new SlackMessageDTO(
                message.ts(),
                message.sentAt(),
                message.reply(),
                message.edited(),
                person(origin, message.author(), message.authorName()),
                message.text(),
                message.url(),
                details == null
                        ? null
                        : new SlackMessageExtrasDTO(
                                details.observedAt(),
                                details.reactions(),
                                details.files().stream()
                                        .map(file -> new SlackFileDTO(file.type(), file.bytes(), file.name()))
                                        .toList()));
    }

    /** Null for a person whose name this reader does not get: a bare member ID says nothing outside Slack. */
    private static @Nullable Visible person(ProviderReference.Origin origin, String subject, @Nullable String name) {
        return name == null ? null : origin.person(subject, null, name, null);
    }

    private static Instant time(String stamp) {
        return Objects.requireNonNull(SlackTs.toInstant(stamp));
    }
}
