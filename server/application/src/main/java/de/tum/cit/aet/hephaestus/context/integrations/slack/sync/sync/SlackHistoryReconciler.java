package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.HistoryPage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackLiveMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackSyncWrites;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackHistory;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Removes stored messages that Slack no longer holds, as a {@code message_deleted} event would. The event is lost when
 * Slack gives up on delivery or when it ages out of the stream during an outage, and the text would otherwise stay until
 * the retention sweep.
 *
 * <p>A removal is irreversible, so it needs proof:
 * <ul>
 *   <li>The stored rows are read before Slack is. A row that exists at that moment was posted before the read, so a
 *       message that arrives during the read is never taken for a deleted one. The newest {@link #SETTLING} stay out, so
 *       a clock difference or a lagging Slack read cannot make a new message look deleted.</li>
 *   <li>A range is compared only after every page of it was read. Any error, an exhausted budget, a consent change or a
 *       cancellation removes nothing from it.</li>
 *   <li>History holds thread roots only, so a reply is compared only with a complete read of its own thread.</li>
 *   <li>Only the last {@link SlackHistory#VISIBLE_HISTORY} are compared, measured when the rows are read: Slack's free plan hides
 *       history older than 90 days from the API, so its absence there proves nothing. The day short of 90 absorbs a read
 *       that ends later than it starts and a cut that Slack does not specify to the hour.</li>
 * </ul>
 *
 * <p>The pass over older messages never ingests. It reads ranges below the watermark, which can hold paused gaps and
 * messages of people who later opted out, so only a row that is already stored can change.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackHistoryReconciler {

    private static final Logger log = LoggerFactory.getLogger(SlackHistoryReconciler.class);

    static final Duration SETTLING = Duration.ofMinutes(10);
    private static final long SECONDS_PER_DAY = Duration.ofDays(1).toSeconds();
    private static final String DELETED_ROOT_WITH_REPLIES = "tombstone";

    private final SlackMessageRepository messageRepository;
    private final SlackSyncWrites writes;
    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackMessageService slackMessageService;
    private final SlackIngestService ingestService;
    private final SlackSyncProperties properties;
    private final Clock clock;
    private final ObjectMapper json;

    public SlackHistoryReconciler(
            SlackMessageRepository messageRepository,
            SlackSyncWrites writes,
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackMessageService slackMessageService,
            SlackIngestService ingestService,
            SlackSyncProperties properties,
            Clock clock,
            ObjectMapper json) {
        this.json = json;
        this.messageRepository = messageRepository;
        this.writes = writes;
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.slackMessageService = slackMessageService;
        this.ingestService = ingestService;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * The live rows whose thread root lies in the range, and what Hephaestus wrote there. Read this before Slack is read
     * for the same range.
     */
    List<SlackLiveMessage> stored(long workspaceId, String teamId, String channelId, String oldest, String latest) {
        Instant now = clock.instant();
        String visible = SlackTs.ofInstant(now.minus(SlackHistory.VISIBLE_HISTORY));
        String settled = SlackTs.ofInstant(now.minus(SETTLING));
        String from = SlackTs.compare(oldest, visible) >= 0 ? oldest : visible;
        String to = SlackTs.compare(latest, settled) <= 0 ? latest : settled;
        var rows = new ArrayList<>(messageRepository.findLiveInThreadRange(workspaceId, teamId, channelId, from, to));
        messageRepository
                .findOwnInThreadRange(workspaceId, teamId, channelId, from, to)
                .forEach(own -> rows.add(new SlackLiveMessage(own.getTs(), own.getRoot())));
        return rows;
    }

    /**
     * Compare stored rows with a complete read of their range.
     *
     * @param returned everything Slack returned for the range, by {@code ts}, before any filter
     * @return whether every stored reply was compared too
     */
    boolean removeAbsent(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            List<SlackLiveMessage> stored,
            Map<String, Message> returned,
            SlackSyncBudget repliesBudget,
            BooleanSupplier cancelled) {
        Map<String, List<SlackLiveMessage>> threads =
                stored.stream().collect(Collectors.groupingBy(SlackLiveMessage::rootTs));
        boolean complete = true;
        for (Map.Entry<String, List<SlackLiveMessage>> thread : threads.entrySet()) {
            Message root = returned.get(thread.getKey());
            if (root == null || DELETED_ROOT_WITH_REPLIES.equals(root.getSubtype())) {
                thread.getValue().stream().filter(row -> !row.isReply()).forEach(row -> remove(channel, row));
            }
            List<SlackLiveMessage> replies =
                    thread.getValue().stream().filter(SlackLiveMessage::isReply).toList();
            int repliesInSlack = root == null || root.getReplyCount() == null ? 0 : root.getReplyCount();
            if (properties.repliesEnabled() && !replies.isEmpty() && replies.size() != repliesInSlack) {
                complete &=
                        removeAbsentReplies(connection, channel, thread.getKey(), replies, repliesBudget, cancelled);
            }
        }
        return complete;
    }

    /**
     * Compare the stored messages below each channel's watermark with Slack, one UTC day of thread roots at a time,
     * newest first. Each channel keeps its place across nights, and the channel that finished a full pass longest ago
     * goes first. Its history and replies reads share one budget, so the window sync cannot starve it of replies.
     *
     * @return how many channels failed; a connection that ends stops the check and counts once
     */
    int reconcileOlder(
            MessageGrant connection,
            List<SlackMonitoredChannel> channels,
            String retentionFloor,
            @Nullable Instant startedAt,
            BooleanSupplier cancelled) {
        if (properties.reconcileRequestBudget() == 0) {
            return 0;
        }
        long workspaceId = connection.workspaceId();
        SlackSyncBudget budget =
                new SlackSyncBudget(properties.reconcileRequestBudget(), properties.historyRequestInterval());
        Instant checkedAt = monitoredChannelRepository.databaseNow();
        List<SlackMonitoredChannel> stalestFirst = channels.stream()
                .sorted(Comparator.comparing(
                        SlackMonitoredChannel::getHistoryCheckedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
        int failed = 0;
        for (SlackMonitoredChannel channel : stalestFirst) {
            if (cancelled.getAsBoolean() || !budget.available()) {
                break;
            }
            Instant checked = channel.getHistoryCheckedAt();
            if (startedAt != null && checked != null && !checked.isBefore(startedAt)) continue;
            try {
                reconcileChannel(connection, channel, retentionFloor, budget, checkedAt, cancelled);
            } catch (ConnectionEndedException | SyncRunLostException stop) {
                throw stop;
            } catch (SlackSyncWrites.Changed changed) {
                // The next read uses the new state.
            } catch (RuntimeException e) {
                if (cancelled.getAsBoolean()) break;
                if (SlackChannelHistorySyncService.hasLostConnection(e)) {
                    failed++;
                    log.warn(
                            "slack.sync: the connection of workspaceId={} ended during its deletion check",
                            workspaceId);
                    break;
                }
                // The cursor stays for a retry; the channel goes to the back so a day that keeps failing holds no one.
                String reason = SlackChannelHistorySyncService.reasonOf(e);
                try {
                    writes.write(channel, () -> {
                        monitoredChannelRepository.deferHistoryCheck(
                                workspaceId, channel.getSlackChannelId(), checkedAt);
                        monitoredChannelRepository.recordHistorySyncError(
                                workspaceId, channel.getSlackChannelId(), "Deletion check failed (" + reason + ")");
                    });
                } catch (SlackSyncWrites.Changed changed) {
                    continue;
                }
                failed++;
                log.warn(
                        "slack.sync: deletion check failed for workspaceId={} channelId={}: {}",
                        workspaceId,
                        channel.getSlackChannelId(),
                        reason);
            }
        }
        return failed;
    }

    /** Continue one channel's pass from where it stopped, until it ends or a read cannot finish. */
    private void reconcileChannel(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            String retentionFloor,
            SlackSyncBudget budget,
            Instant checkedAt,
            BooleanSupplier cancelled) {
        long workspaceId = connection.workspaceId();
        String channelId = channel.getSlackChannelId();
        String watermark = channel.getLastHistorySyncedTs();
        Instant announcedAt = channel.getConsentAnnouncedAt();
        if (announcedAt == null || watermark == null) {
            return;
        }
        // Stored messages go back before the announcement only where activation read the history. Elsewhere the
        // announcement stays the floor: such a channel was told that earlier history is not read.
        String announced = SlackTs.ofInstant(announcedAt);
        String first = messageRepository.findOldestLiveTs(workspaceId, channel.getSlackTeamId(), channelId);
        if (first == null || SlackTs.compare(announced, first) < 0) {
            first = announced;
        }
        String oldest = SlackTs.compare(first, retentionFloor) >= 0 ? first : retentionFloor;
        String cursor = channel.getHistoryCheckCursorTs();
        NavigableMap<Long, List<SlackLiveMessage>> days = new TreeMap<>(Collections.reverseOrder());
        if (SlackTs.compare(oldest, watermark) < 0) {
            for (SlackLiveMessage row : stored(workspaceId, channel.getSlackTeamId(), channelId, oldest, watermark)) {
                Long micros = SlackTs.toEpochMicros(row.rootTs());
                if (micros != null && (cursor == null || SlackTs.compare(row.rootTs(), cursor) < 0)) {
                    days.computeIfAbsent(micros / 1_000_000L / SECONDS_PER_DAY, day -> new ArrayList<>())
                            .add(row);
                }
            }
        }
        if (days.isEmpty()) {
            if (cursor != null || channel.getHistoryCheckedAt() == null) {
                writes.write(
                        channel,
                        () -> monitoredChannelRepository.completeHistoryCheck(workspaceId, channelId, checkedAt));
            }
            return;
        }
        for (Map.Entry<Long, List<SlackLiveMessage>> day : days.entrySet()) {
            boolean wholeBudgetLeft = budget.used() == 0;
            Map<String, Message> returned = readRange(connection, channel, day.getValue(), budget, cancelled);
            String dayStart = SlackTs.ofInstant(Instant.ofEpochSecond(day.getKey() * SECONDS_PER_DAY));
            if (returned == null || !removeAbsent(connection, channel, day.getValue(), returned, budget, cancelled)) {
                if (wholeBudgetLeft && !budget.available() && !cancelled.getAsBoolean()) {
                    // A day that one night's whole budget cannot read would hold the channel forever: pass it.
                    log.warn(
                            "slack.sync: one day of workspaceId={} channelId={} needs more than the deletion check"
                                    + " budget",
                            workspaceId,
                            channelId);
                    writes.write(
                            channel,
                            () -> monitoredChannelRepository.recordHistoryCheckCursor(
                                    workspaceId, channelId, dayStart));
                }
                return;
            }
            writes.write(
                    channel,
                    () -> monitoredChannelRepository.recordHistoryCheckCursor(workspaceId, channelId, dayStart));
        }
        writes.write(channel, () -> monitoredChannelRepository.completeHistoryCheck(workspaceId, channelId, checkedAt));
    }

    /** Every message Slack returns for the range of these rows by {@code ts}, or {@code null} when the read stopped. */
    private @Nullable Map<String, Message> readRange(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            List<SlackLiveMessage> rows,
            SlackSyncBudget budget,
            BooleanSupplier cancelled) {
        String channelId = channel.getSlackChannelId();
        Comparator<String> byInstant = SlackTs::compare;
        List<String> roots = rows.stream().map(SlackLiveMessage::rootTs).toList();
        String oldest = Collections.min(roots, byInstant);
        String latest = Collections.max(roots, byInstant);
        Map<String, Message> returned = new HashMap<>();
        String cursor = null;
        do {
            if (!budget.acquire(cancelled) || !writes.stillActive(channel)) {
                return null;
            }
            HistoryPage page = slackMessageService.fetchHistoryPage(
                    connection, channelId, oldest, latest, cursor, properties.historyPageLimit());
            if (cancelled.getAsBoolean()) return null;
            for (Message message : page.messages()) {
                returned.put(message.getTs(), message);
                refreshEdit(channel, message);
                writes.write(channel, () -> updateDetails(connection, channel, message, page.scopes()));
            }
            cursor = page.nextCursor();
        } while (cursor != null);
        return returned;
    }

    /** @return whether the whole thread was read and compared */
    private boolean removeAbsentReplies(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            String rootTs,
            List<SlackLiveMessage> replies,
            SlackSyncBudget repliesBudget,
            BooleanSupplier cancelled) {
        String channelId = channel.getSlackChannelId();
        Set<String> present = new HashSet<>();
        String cursor = null;
        do {
            if (!repliesBudget.acquire(cancelled) || !writes.stillActive(channel)) {
                return false;
            }
            HistoryPage page;
            try {
                page = slackMessageService.fetchRepliesPage(
                        connection, channelId, rootTs, rootTs, cursor, properties.historyPageLimit());
            } catch (SlackSendException e) {
                if (!"thread_not_found".equals(e.slackError())) {
                    throw e;
                }
                page = new HistoryPage(List.of(), null);
            }
            if (cancelled.getAsBoolean()) return false;
            var scopes = page.scopes();
            for (Message reply : page.messages()) {
                present.add(reply.getTs());
                refreshEdit(channel, reply);
                writes.write(channel, () -> updateDetails(connection, channel, reply, scopes));
            }
            cursor = page.nextCursor();
        } while (cursor != null);
        replies.stream().filter(reply -> !present.contains(reply.slackTs())).forEach(reply -> remove(channel, reply));
        return true;
    }

    /** Update only a message that survived ingestion and has the same author, text and edit time. */
    void updateDetails(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            Message message,
            SlackMessageDetails.Scopes scopes) {
        var epoch = channel.getConsentAnnouncementId();
        var floor = channel.getIngestAfter();
        var ts = message.getTs();
        var author = message.getUser();
        var body = message.getText();
        if (epoch == null
                || floor == null
                || !Long.valueOf(connection.connectionId()).equals(channel.getConnectionId())
                || connection.workspaceId() != channel.getWorkspaceId()
                || !connection.teamId().equals(channel.getSlackTeamId())
                || ts == null
                || SlackTs.toInstant(ts) == null
                || author == null
                || author.isBlank()
                || body == null
                || body.isBlank()) return;
        var edited = message.getEdited() == null
                ? null
                : SlackTs.toInstant(message.getEdited().getTs());
        if (message.getEdited() != null && edited == null) return;
        var details = SlackMessageDetails.observed(message, connection.teamId(), channel.getSlackChannelId(), scopes);
        messageRepository.replaceDetails(
                connection.workspaceId(),
                new SlackMessageRepository.DetailsMonitor(
                        connection.teamId(),
                        channel.getSlackChannelId(),
                        connection.connectionId(),
                        epoch,
                        floor,
                        channel.getDetailsGeneration()),
                new SlackMessageRepository.ObservedMessage(ts, author, body, edited),
                details == null ? null : json.writeValueAsString(details));
    }

    private void refreshEdit(SlackMonitoredChannel channel, Message message) {
        if (message.getEdited() != null && !DELETED_ROOT_WITH_REPLIES.equals(message.getSubtype())) {
            writes.write(
                    channel,
                    () -> ingestService.refreshEdit(
                            channel.getWorkspaceId(),
                            channel.getSlackTeamId(),
                            channel.getSlackChannelId(),
                            new SlackIngestService.Edit(
                                    message.getTs(),
                                    message.getThreadTs(),
                                    message.getUser(),
                                    message.getText(),
                                    message.getEdited().getTs()),
                            EventSteps.untracked()));
        }
    }

    private void remove(SlackMonitoredChannel channel, SlackLiveMessage message) {
        writes.write(
                channel,
                () -> ingestService.tombstoneMessage(
                        new Receiver(channel.getWorkspaceId(), Objects.requireNonNull(channel.getConnectionId())),
                        channel.getSlackTeamId(),
                        channel.getSlackChannelId(),
                        new SlackIngestService.Deletion(message.slackTs(), message.slackThreadTs()),
                        EventSteps.untracked()));
    }
}
