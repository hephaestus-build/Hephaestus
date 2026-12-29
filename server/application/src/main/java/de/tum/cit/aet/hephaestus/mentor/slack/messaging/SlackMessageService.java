package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import com.slack.api.methods.SlackApiException;
import com.slack.api.methods.SlackApiTextResponse;
import com.slack.api.methods.request.chat.ChatDeleteRequest;
import com.slack.api.methods.request.chat.ChatPostEphemeralRequest;
import com.slack.api.methods.request.chat.ChatPostMessageRequest;
import com.slack.api.methods.request.chat.ChatUpdateRequest;
import com.slack.api.methods.response.chat.ChatPostMessageResponse;
import com.slack.api.methods.response.conversations.ConversationsInfoResponse;
import com.slack.api.methods.response.conversations.ConversationsListResponse;
import com.slack.api.model.Conversation;
import com.slack.api.model.ConversationType;
import com.slack.api.model.Message;
import com.slack.api.model.ResponseMetadata;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.view.View;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Call;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.NotAdmitted;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers.SlackConversation;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics.MembershipStatus;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import okhttp3.FormBody;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.BooleanNode;

/**
 * What Mentor reads and writes in Slack, through the workspace's connection ({@link SlackCalls}). Failures throw
 * {@link SlackSendException} carrying the Slack error code so callers can choose the HTTP mapping.
 */
@Service
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackMessageService implements CapabilityImplementation {

    private static final Logger log = LoggerFactory.getLogger(SlackMessageService.class);
    private static final JsonMapper MEMBERSHIP_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();
    static final String NO_CONNECTION = "no_active_slack_connection";
    private static final int CONVERSATIONS_LIST_PAGE_SIZE = 200;
    private static final int CONVERSATIONS_LIST_MAX_PAGES = 20;

    /**
     * The smallest {@code conversations.history} or {@code conversations.replies} page any install gets: Slack's clamp
     * for distributed non-Marketplace apps. A self-hosted instance's own app gets more. The reconciler reads one page
     * from the question on. When Slack holds more than that page, a reply that the page does not show is not proved
     * absent ({@link Matches#more}).
     */
    private static final int HISTORY_MATCH_LIMIT = 15;

    private static final int OWN_HISTORY_MAX_PAGES = 20;

    private final MessageRequests access;
    private final SlackCalls calls;
    private final OutboundEgressGuard egressGuard;
    private final SlackMetrics metrics;
    private final SlackTime time;

    @Autowired
    public SlackMessageService(
            MessageRequests access, SlackCalls calls, OutboundEgressGuard egressGuard, SlackMetrics metrics) {
        this(access, calls, egressGuard, metrics, SlackTime.SYSTEM);
    }

    /** @param time the time of the throttle budgets; a test passes virtual time, so no throttle wait takes real time */
    SlackMessageService(
            MessageRequests access,
            SlackCalls calls,
            OutboundEgressGuard egressGuard,
            SlackMetrics metrics,
            SlackTime time) {
        this.access = access;
        this.calls = calls;
        this.egressGuard = egressGuard;
        this.metrics = metrics;
        this.time = time;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Capability capability() {
        return Capability.MESSAGING;
    }

    /**
     * A posted message: the conversation it landed in and its {@code ts}. A post addressed to a user id lands in the
     * app's DM with that user, whose channel id the answer names.
     */
    public record Posted(String channelId, String ts) {}

    /** A message to post: where it goes, what it shows, and the metadata that finds it again. */
    public record Outgoing(
            String channelId,
            @Nullable String threadTs,
            List<LayoutBlock> blocks,
            String text,
            Message.@Nullable Metadata metadata) {}

    /**
     * Admits a post after connection setup, immediately before the write. A refusal fails with
     * {@code not_admitted}. A 429 returns to the outbox for a fresh attempt.
     */
    public Posted postAdmitted(long workspaceId, Outgoing post, BooleanSupplier admitAtSend) {
        Objects.requireNonNull(admitAtSend);
        ChatPostMessageRequest built = BoundRoute.postRequest(post);
        String channelId = post.channelId();
        ChatPostMessageResponse response = admitted(
                workspaceId,
                channelId,
                () -> access.find(workspaceId),
                admitAtSend,
                methods -> methods.chatPostMessage(built));
        String postedTo = response.getChannel();
        String ts = response.getTs();
        if (ts == null || ts.isBlank()) throw new SlackSendException(workspaceId, channelId, "invalid_receipt");
        return new Posted(postedTo == null || postedTo.isBlank() ? channelId : postedTo, ts);
    }

    /**
     * The route's connection while it is active and its token can be read. The outbox still proves its binding generation
     * at the send fence.
     */
    public Optional<BoundRoute> bind(Route target, ConnectionPurpose purpose) {
        if (target.transport() != Transport.SLACK
                || !target.channelId().startsWith("D")
                || SlackTs.toEpochMicros(target.sourceTs()) == null) {
            return Optional.empty();
        }
        return access.findWithBot(target.workspaceId(), target.connectionId(), target.teamId(), purpose)
                .filter(calls::isUsable)
                .map(connection -> new BoundRoute(target, connection));
    }

    /** Provider operations on the exact route, all through its one connection. */
    @OutboundEgressGateway
    public final class BoundRoute {
        private final Route target;
        private final MessageGrant connection;

        private BoundRoute(Route target, MessageGrant connection) {
            this.target = target;
            this.connection = connection;
        }

        public boolean observesAskerInDm() {
            if (!isCurrentFullMember(
                    target.workspaceId(), target.teamId(), target.nativeAskerId(), () -> Optional.of(connection))) {
                return false;
            }
            String channelId = target.channelId();
            try {
                var response = read(
                        SlackBackoff.interactive(time),
                        connection,
                        channelId,
                        methods -> methods.conversationsInfo(req -> req.channel(channelId)));
                Conversation dm = response.getChannel();
                if (!response.isOk()
                        || dm == null
                        || !channelId.equals(dm.getId())
                        || !dm.isIm()
                        || dm.isMpim()
                        || dm.isShared()
                        || dm.isExtShared()
                        || !target.nativeAskerId().equals(dm.getUser())) {
                    return false;
                }
            } catch (ThrottleException | SlackApiException | IOException e) {
                throw failure(target.workspaceId(), channelId, e);
            }
            return readMatches(
                            message -> target.sourceTs().equals(message.getTs())
                                            && target.nativeAskerId().equals(message.getUser())
                                            && exactParent(message)
                                    ? Candidate.MATCH
                                    : Candidate.IGNORE,
                            1)
                    .ts()
                    .contains(target.sourceTs());
        }

        private static ChatPostMessageRequest postRequest(Outgoing post) {
            var request = ChatPostMessageRequest.builder()
                    .channel(post.channelId())
                    .blocks(post.blocks())
                    .text(post.text())
                    .unfurlLinks(false)
                    .unfurlMedia(false)
                    .metadata(post.metadata());
            String parent = post.threadTs();
            if (parent != null && !parent.isBlank()) request.threadTs(parent);
            return request.build();
        }

        public Posted post(
                List<LayoutBlock> blocks, String text, DeliveryKeys.SlackPayload delivery, BooleanSupplier admit) {
            if (!egressGuard.deliveryAllowed("slack.write")) {
                throw new SlackSendException(target.workspaceId(), target.channelId(), "silent_mode_engaged");
            }
            var metadata = Message.Metadata.builder()
                    .eventType(DeliveryKeys.SLACK_EVENT_TYPE)
                    .eventPayload(delivery.toMetadata())
                    .build();
            long workspace = target.workspaceId();
            String channel = target.channelId();
            var request = postRequest(new Outgoing(channel, target.outboundParent(), blocks, text, metadata));
            var response = admitted(
                    workspace,
                    channel,
                    () -> Optional.of(connection),
                    admit,
                    methods -> methods.chatPostMessage(request));
            String ts = response.getTs();
            Message message = response.getMessage();
            if (!channel.equals(response.getChannel())
                    || ts == null
                    || SlackTs.compare(ts, target.sourceTs()) <= 0
                    || message == null
                    || !ts.equals(message.getTs())
                    || !exactParent(message)) {
                throw new SlackSendException(workspace, channel, "invalid_receipt");
            }
            return new Posted(channel, ts);
        }

        /**
         * Deletes one message of the app's bot in the route's direct message with {@code chat.delete}. The request is
         * admitted at its send boundary and sent once. Throws {@link SlackSendException} with Slack's error.
         */
        public void delete(String ts, BooleanSupplier admit) {
            long workspace = target.workspaceId();
            String channel = target.channelId();
            var request = ChatDeleteRequest.builder().channel(channel).ts(ts).build();
            var response = admitted(
                    workspace, channel, () -> Optional.of(connection), admit, methods -> methods.chatDelete(request));
            if (!channel.equals(response.getChannel()) || !ts.equals(response.getTs())) {
                throw new SlackSendException(workspace, channel, "invalid_receipt");
            }
        }

        /** The posts that carry this delivery key; a restore reads the same key from the same metadata. */
        public Matches readPost(String deliveryKey, int maxPages) {
            return readMatches(
                    message -> {
                        Message.Metadata metadata = message.getMetadata();
                        if (metadata == null
                                || metadata.getEventType() == null
                                || metadata.getEventType().isBlank()) {
                            // Slack can identify a bot post by bot_id alone. Missing author or metadata
                            // may hide the write whose receipt we lost.
                            String author = message.getUser();
                            String ts = message.getTs();
                            boolean possibleAuthor = author == null || author.isBlank() || connection.isBot(author);
                            return possibleAuthor
                                            && (SlackTs.toEpochMicros(ts) == null
                                                    || SlackTs.compare(ts, target.sourceTs()) > 0)
                                    ? Candidate.INCOMPLETE
                                    : Candidate.IGNORE;
                        }
                        if (!DeliveryKeys.SLACK_EVENT_TYPE.equals(metadata.getEventType())) return Candidate.IGNORE;
                        var payload = DeliveryKeys.SlackPayload.fromMetadata(metadata.getEventPayload());
                        if (payload.isEmpty()) return Candidate.INCOMPLETE;
                        if (!deliveryKey.equals(payload.get().key())) return Candidate.IGNORE;
                        return connection.isBot(message.getUser())
                                        && exactParent(message)
                                        && SlackTs.compare(message.getTs(), target.sourceTs()) > 0
                                ? Candidate.MATCH
                                : Candidate.INCOMPLETE;
                    },
                    maxPages);
        }

        private Matches readMatches(Function<Message, Candidate> matcher, int maxPages) {
            return readMessages(
                    connection, target.channelId(), target.outboundParent(), target.sourceTs(), matcher, maxPages);
        }

        private boolean exactParent(Message message) {
            String parent = message.getThreadTs();
            return Objects.equals(target.outboundParent(), Objects.equals(parent, message.getTs()) ? null : parent);
        }
    }

    /**
     * Deletes one message of the app's bot with {@code chat.delete}, through the workspace's active connection for the
     * team. Slack lets a bot token delete only the bot's own messages. The request is admitted at its send boundary and
     * sent once; a 429 returns to the caller. Throws {@link SlackSendException} with Slack's error.
     */
    public void deleteOwnMessage(
            long workspaceId,
            String teamId,
            String channelId,
            String ts,
            ConnectionPurpose purpose,
            BooleanSupplier admitAtSend) {
        var request = ChatDeleteRequest.builder().channel(channelId).ts(ts).build();
        admitted(
                workspaceId,
                channelId,
                () -> access.find(workspaceId, teamId, purpose, () -> true),
                admitAtSend,
                methods -> methods.chatDelete(request));
    }

    /**
     * Replaces the content of one message of the app's bot with {@code chat.update}, admitted and sent like {@link
     * #deleteOwnMessage}. Slack keeps the message's metadata, because the request names none.
     */
    public void updateOwnMessage(
            long workspaceId,
            String teamId,
            String channelId,
            String ts,
            EphemeralMessage message,
            BooleanSupplier admitAtSend) {
        var request = ChatUpdateRequest.builder()
                .channel(channelId)
                .ts(ts)
                .blocks(message.blocks())
                .text(message.fallback())
                .build();
        admitted(
                workspaceId,
                channelId,
                () -> access.find(workspaceId, teamId, ConnectionPurpose.WORK, () -> true),
                admitAtSend,
                methods -> methods.chatUpdate(request));
    }

    /**
     * Post an <strong>ephemeral</strong> message via {@code chat.postEphemeral} — visible only to {@code slackUserId}
     * in {@code channelId} and gone on reload. Throws {@link SlackSendException} carrying the Slack error so the
     * caller can log-and-swallow (the notice is best-effort).
     */
    public void sendEphemeralForWorkspace(
            long workspaceId, String channelId, String slackUserId, List<LayoutBlock> blocks, String fallback) {
        sendEphemeral(
                workspaceId,
                new Reader(channelId, slackUserId),
                new EphemeralMessage(blocks, fallback),
                () -> access.find(workspaceId));
    }

    public void sendEphemeralForTeam(
            long workspaceId,
            String teamId,
            Reader reader,
            EphemeralMessage message,
            ConnectionPurpose purpose,
            BooleanSupplier eligible) {
        sendEphemeral(workspaceId, reader, message, () -> access.find(workspaceId, teamId, purpose, eligible));
    }

    private void sendEphemeral(
            long workspaceId, Reader reader, EphemeralMessage message, Supplier<Optional<MessageGrant>> connection) {
        ChatPostEphemeralRequest request = ChatPostEphemeralRequest.builder()
                .channel(reader.channelId())
                .user(reader.slackUserId())
                .blocks(message.blocks())
                .text(message.fallback())
                .build();
        send(workspaceId, reader.channelId(), connection, methods -> methods.chatPostEphemeral(request));
    }

    public record EphemeralMessage(List<LayoutBlock> blocks, String fallback) {}

    /** The one person who sees an ephemeral message, and the channel that shows it. */
    public record Reader(String channelId, String slackUserId) {}

    /** @param replaces the hash of the view that this one may replace, or null for any */
    public record HomeView(View view, @Nullable String replaces) {}

    /** Whether the workspace has an active Slack connection whose bot token Hephaestus can use. */
    public boolean isConnected(long workspaceId) {
        return access.find(workspaceId).filter(calls::isUsable).isPresent();
    }

    /** The connection that is active now, for a loop over pages: a call after its end fails and sends nothing. */
    public Optional<MessageGrant> connection(long workspaceId) {
        return access.find(workspaceId);
    }

    /** A write that waits for a limit within the interactive budget. Silent Mode is asked again before each attempt. */
    private <T extends SlackApiTextResponse> void send(
            long workspaceId, String channel, Supplier<Optional<MessageGrant>> connection, Call<T> call) {
        write(
                workspaceId,
                channel,
                connection,
                grant -> callHonoringRateLimit(SlackBackoff.interactive(time), () -> {
                    egressGuard.requireDeliveryAllowed("slack.write");
                    return calls.send(grant, call);
                }));
    }

    /**
     * A post, an update or a delete, sent once: a limit returns to the caller. The outbox also checks Silent Mode under
     * its admission, after taking the source lock.
     */
    private <T extends SlackApiTextResponse> T admitted(
            long workspaceId,
            String channel,
            Supplier<Optional<MessageGrant>> connection,
            BooleanSupplier admit,
            Call<T> call) {
        return write(workspaceId, channel, connection, grant -> {
            egressGuard.requireDeliveryAllowed("slack.write");
            return calls.sendAdmitted(grant, admit, call);
        });
    }

    @FunctionalInterface
    private interface Attempt<T> {
        T under(MessageGrant grant) throws SlackApiException, IOException;
    }

    /** Silent Mode refuses a write before anything reads the connection, and again when the attempt asks. */
    private <T extends SlackApiTextResponse> T write(
            long workspaceId, String channel, Supplier<Optional<MessageGrant>> connection, Attempt<T> attempt) {
        if (!egressGuard.deliveryAllowed("slack.write")) {
            throw new SlackSendException(workspaceId, channel, "silent_mode_engaged");
        }
        try {
            T response = attempt.under(
                    connection.get().orElseThrow(() -> new SlackSendException(workspaceId, channel, NO_CONNECTION)));
            if (!response.isOk()) {
                String error = response.getError();
                throw new SlackSendException(workspaceId, channel, error == null ? "unknown" : error);
            }
            return response;
        } catch (OutboundEgressSuppressedException e) {
            throw new SlackSendException(workspaceId, channel, "silent_mode_engaged", e);
        } catch (ConnectionEndedException e) {
            throw new SlackSendException(workspaceId, channel, NO_CONNECTION, e);
        } catch (NotAdmitted e) {
            throw new SlackSendException(workspaceId, channel, "not_admitted", e);
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, channel, e);
        }
    }

    private SlackSendException failure(long workspaceId, String channel, Exception cause) {
        if (cause instanceof ThrottleException limited) {
            // The outbox stores retry delays in whole seconds. Round up to preserve the provider deadline.
            long seconds = Math.ceilDiv(SlackBackoff.millisUntil(limited.until(), time.now()), 1000);
            return new SlackSendException(
                    workspaceId, channel, "ratelimited", TimeUnit.SECONDS.toMillis(seconds), cause);
        }
        return new SlackSendException(workspaceId, channel, "transport_failure", cause);
    }

    /**
     * The messages that a filter takes from one page of Slack history.
     *
     * @param ts the {@code ts} of each message that the filter takes, oldest first
     * @param more whether Slack holds more messages than the page: a message that the page does not show can still be
     *     in Slack, so an empty {@code ts} does not prove that it is absent
     */
    public record Matches(List<String> ts, boolean more) {

        /** Whether a history or replies page has more after it: Slack tells it by {@code has_more} or a cursor. */
        static boolean holdsMore(boolean hasMore, @Nullable ResponseMetadata metadata) {
            String cursor = metadata == null ? null : metadata.getNextCursor();
            return hasMore || (cursor != null && !cursor.isBlank());
        }
    }

    /**
     * The messages posted at or after {@code oldest} that {@code match} accepts, read with their metadata: from the top
     * level of the channel, or from the replies of {@code threadTs}. Reads at most {@code maxPages} pages; an unfinished
     * search never proves absence.
     *
     * @throws SlackSendException when Slack could not be read, so the caller cannot conclude the message is absent
     */
    public Matches readWorkspaceMessages(
            long workspaceId,
            String channel,
            @Nullable String threadTs,
            String oldest,
            Predicate<Message> match,
            int maxPages) {
        return readMessages(
                activeConnection(workspaceId, channel),
                channel,
                threadTs,
                oldest,
                message -> match.test(message) ? Candidate.MATCH : Candidate.IGNORE,
                maxPages);
    }

    /**
     * Where a message of the app's bot can be.
     *
     * @param threadTs the thread whose replies are read; {@code null} for the top level of the channel
     * @param oldest the Slack timestamp that the history is read from
     */
    public record History(
            long workspaceId,
            String team,
            String channel,
            @Nullable String threadTs,
            String oldest) {}

    /**
     * The messages of the app's bot in this history that {@code match} accepts, read through the workspace's connection
     * for the team.
     */
    public Matches readOwnMessages(History history, ConnectionPurpose purpose, Predicate<Message> match) {
        var connection = access.findWithBot(history.workspaceId(), history.team(), purpose)
                .orElseThrow(() -> new SlackSendException(history.workspaceId(), history.channel(), NO_CONNECTION));
        return readMessages(
                connection,
                history.channel(),
                history.threadTs(),
                history.oldest(),
                message -> {
                    if (!match.test(message)) return Candidate.IGNORE;
                    String author = message.getUser();
                    if (author == null) return Candidate.INCOMPLETE;
                    return connection.isBot(author) ? Candidate.MATCH : Candidate.IGNORE;
                },
                OWN_HISTORY_MAX_PAGES);
    }

    private enum Candidate {
        IGNORE,
        MATCH,
        INCOMPLETE
    }

    private Matches readMessages(
            MessageGrant connection,
            String channel,
            @Nullable String threadTs,
            String oldest,
            Function<Message, Candidate> match,
            int maxPages) {
        if (maxPages < 1) throw new IllegalArgumentException("Readback needs at least one page");
        long workspaceId = connection.workspaceId();
        long deadline = time.nanoTime() + Duration.ofSeconds(30).toNanos();
        // Consent readback shares one short budget so a throttled later page leaves time for the write fence.
        var budget = maxPages == 1 ? SlackBackoff.history(time) : SlackBackoff.interactive(time);
        String cursor = null;
        try {
            for (int page = 0; page < maxPages; page++) {
                String pageCursor = cursor;
                List<Message> messages;
                String error;
                boolean more;
                String nextCursor;
                if (threadTs == null) {
                    var r = read(
                            budget,
                            connection,
                            channel,
                            methods -> methods.conversationsHistory(req -> req.channel(channel)
                                    .oldest(oldest)
                                    .inclusive(true)
                                    .includeAllMetadata(true)
                                    .cursor(pageCursor)
                                    .limit(HISTORY_MATCH_LIMIT)));
                    messages = r.getMessages();
                    error = r.isOk() ? null : Objects.requireNonNullElse(r.getError(), "unknown");
                    var responseMetadata = r.getResponseMetadata();
                    more = Matches.holdsMore(r.isHasMore(), responseMetadata);
                    nextCursor = responseMetadata == null ? null : responseMetadata.getNextCursor();
                } else {
                    var r = read(
                            budget,
                            connection,
                            channel,
                            methods -> methods.conversationsReplies(req -> req.channel(channel)
                                    .ts(threadTs)
                                    .oldest(oldest)
                                    .inclusive(true)
                                    .includeAllMetadata(true)
                                    .cursor(pageCursor)
                                    .limit(HISTORY_MATCH_LIMIT)));
                    messages = r.getMessages();
                    error = r.isOk() ? null : Objects.requireNonNullElse(r.getError(), "unknown");
                    var responseMetadata = r.getResponseMetadata();
                    more = Matches.holdsMore(r.isHasMore(), responseMetadata);
                    nextCursor = responseMetadata == null ? null : responseMetadata.getNextCursor();
                }
                if (error != null) throw new SlackSendException(workspaceId, channel, error);
                if (messages == null) return new Matches(List.of(), true);
                List<String> matched = new ArrayList<>();
                for (Message message : messages) {
                    Candidate candidate = match.apply(message);
                    String ts = message.getTs();
                    if (candidate == Candidate.INCOMPLETE
                            || (candidate == Candidate.MATCH && (ts == null || ts.isBlank()))) {
                        return new Matches(List.of(), true);
                    }
                    if (candidate == Candidate.MATCH && ts != null) matched.add(ts);
                }
                matched.sort(SlackTs::compare);
                if (!matched.isEmpty() || !more) return new Matches(List.copyOf(matched), more);
                if (nextCursor == null || nextCursor.isBlank() || time.nanoTime() >= deadline)
                    return new Matches(List.of(), true);
                cursor = nextCursor;
            }
            return new Matches(List.of(), true);
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, channel, e);
        }
    }

    /**
     * Publish (replace) the App Home tab view for one member via {@code views.publish}. Throws
     * {@link SlackSendException} carrying the Slack error so the caller can log-and-swallow (App Home render is
     * best-effort).
     */
    public void publishHomeView(
            long workspaceId,
            String teamId,
            String slackUserId,
            HomeView home,
            ConnectionPurpose purpose,
            BooleanSupplier eligible) {
        try {
            send(
                    workspaceId,
                    slackUserId,
                    () -> access.find(workspaceId, teamId, purpose, eligible),
                    methods -> methods.viewsPublish(
                            req -> req.userId(slackUserId).view(home.view()).hash(home.replaces())));
        } catch (SlackSendException e) {
            if (!"silent_mode_engaged".equals(e.slackError())) {
                throw e;
            }
        }
    }

    /**
     * Confirms full membership from Slack for this admission. Positive results are never cached: a workspace member
     * can leave or become a guest between two deliveries, even if no membership event reached us.
     * Throws when Slack cannot confirm membership, so the inbox can try the lookup again.
     */
    public boolean isCurrentFullMember(long workspaceId, String teamId, String subject) {
        return isCurrentFullMember(workspaceId, teamId, subject, () -> access.find(workspaceId));
    }

    private boolean isCurrentFullMember(
            long workspaceId, String teamId, String subject, Supplier<Optional<MessageGrant>> connection) {
        return currentFullMember(workspaceId, teamId, subject, connection, true).isPresent();
    }

    private Optional<JsonNode> currentFullMember(
            long workspaceId,
            String teamId,
            String subject,
            Supplier<Optional<MessageGrant>> connection,
            boolean directMessage) {
        MembershipStatus status;
        @Nullable Throwable cause = null;
        Optional<JsonNode> member = Optional.empty();
        try {
            var active = connection.get().orElseThrow(() -> new ConnectionEndedException(workspaceId));
            var response = callHonoringRateLimit(SlackBackoff.interactive(time), () -> readMembership(active, subject));
            status = SlackMembership.status(response, teamId, subject);
            if (status == MembershipStatus.CONFIRMED) member = Optional.of(response.path("user"));
        } catch (ConnectionEndedException | CredentialUnreadableException | MissingCredentialKeyException unavailable) {
            status = MembershipStatus.CREDENTIAL;
        } catch (ThrottleException limited) {
            status = MembershipStatus.RATE_LIMITED;
            cause = limited;
        } catch (SlackApiException unavailable) {
            var response = unavailable.getResponse();
            status = MembershipStatus.PROVIDER;
            if (response != null) {
                cause = SlackMembership.httpFailure(HttpStatusCode.valueOf(response.code()));
            }
        } catch (RestClientResponseException unavailable) {
            status = MembershipStatus.PROVIDER;
            cause = unavailable;
        } catch (IOException unavailable) {
            status = MembershipStatus.TRANSPORT;
            cause = unavailable;
        } catch (JacksonException malformed) {
            status = MembershipStatus.PAYLOAD;
        }
        if (directMessage) metrics.recordMembershipLookup(status);
        if (status.unconfirmed()) {
            log.warn(
                    "Slack {} membership lookup failed: workspace={} reason={}",
                    directMessage ? "DM" : "channel",
                    workspaceId,
                    status.reason());
            throw new SlackMembershipUnavailableException(status, cause);
        }
        return member;
    }

    private JsonNode readMembership(MessageGrant connection, String subject) throws IOException, SlackApiException {
        // The SDK's User type maps missing flags to false. Admission needs explicit values for the required flags.
        return calls.read(connection, membershipRequest("users.info", new FormBody.Builder().add("user", subject)));
    }

    private static Call<JsonNode> membershipRequest(String method, FormBody.Builder form) {
        return methods -> {
            try (var response = methods.runPostForm(form, method)) {
                if (!response.isSuccessful()) throw new SlackApiException(response, "");
                var body = response.body();
                if (body == null) throw new IOException("Slack response has no body");
                return MEMBERSHIP_JSON.readTree(body.byteStream());
            }
        };
    }

    enum ChannelAccess {
        PUBLIC,
        PRIVATE,
        UNAVAILABLE
    }

    /** The SDK maps an absent is_private to false. Only explicit channel flags can grant access. */
    ChannelAccess channelAccess(MessageGrant grant, String channel, String subject) {
        try {
            if (currentFullMember(grant.workspaceId(), grant.teamId(), subject, () -> Optional.of(grant), false)
                    .isEmpty()) {
                return ChannelAccess.UNAVAILABLE;
            }
            var response = calls.read(
                    grant, membershipRequest("conversations.info", new FormBody.Builder().add("channel", channel)));
            var info = response.path("channel");
            if (!BooleanNode.TRUE.equals(response.path("ok"))
                    || !channel.equals(info.path("id").asString(""))
                    || !grant.teamId().equals(info.path("context_team_id").asString(""))
                    || !BooleanNode.TRUE.equals(info.path("is_member"))
                    || !BooleanNode.FALSE.equals(info.path("is_archived"))
                    || !BooleanNode.FALSE.equals(info.path("is_im"))
                    || !BooleanNode.FALSE.equals(info.path("is_mpim"))
                    || !info.path("is_private").isBoolean()) {
                return ChannelAccess.UNAVAILABLE;
            }
            boolean restricted = BooleanNode.TRUE.equals(info.path("is_private"));
            // Slack identifies private channels created before March 2021 as groups.
            if (BooleanNode.TRUE.equals(info.path("is_group"))
                    && BooleanNode.FALSE.equals(info.path("is_channel"))
                    && restricted) return ChannelAccess.PRIVATE;
            if (!BooleanNode.TRUE.equals(info.path("is_channel")) || !BooleanNode.FALSE.equals(info.path("is_group")))
                return ChannelAccess.UNAVAILABLE;
            return restricted ? ChannelAccess.PRIVATE : ChannelAccess.PUBLIC;
        } catch (SlackMembershipUnavailableException
                | ThrottleException
                | SlackApiException
                | IOException
                | JacksonException
                | ConnectionEndedException
                | CredentialUnreadableException
                | MissingCredentialKeyException unavailable) {
            return ChannelAccess.UNAVAILABLE;
        }
    }

    /** Read the name and full membership from the same Slack response before adding a channel author to the roster. */
    public Optional<String> humanDisplayName(long workspaceId, String teamId, String subject) {
        return currentFullMember(workspaceId, teamId, subject, () -> access.find(workspaceId), false)
                .flatMap(user -> {
                    var profile = user.path("profile");
                    String name = profile.path("display_name").asString("");
                    if (name.isBlank()) name = profile.path("real_name").asString("");
                    if (name.isBlank()) name = user.path("name").asString("");
                    return name.isBlank() ? Optional.empty() : Optional.of(name);
                });
    }

    public List<SlackConversationInfo> listConversations(long workspaceId) {
        Optional<MessageGrant> connection = access.find(workspaceId);
        if (connection.isEmpty()) {
            log.debug("Slack conversations.list skipped: no connection for workspaceId={}", workspaceId);
            return List.of();
        }

        List<SlackConversationInfo> channels = new ArrayList<>();
        String cursor = "";
        int pages = 0;
        try {
            do {
                String pageCursor = cursor;
                ConversationsListResponse response = callHonoringRateLimit(
                        SlackBackoff.interactive(time),
                        () -> calls.read(
                                connection.get(),
                                methods -> methods.conversationsList(req -> req.types(List.of(
                                                ConversationType.PUBLIC_CHANNEL, ConversationType.PRIVATE_CHANNEL))
                                        .excludeArchived(false)
                                        .limit(CONVERSATIONS_LIST_PAGE_SIZE)
                                        .cursor(pageCursor))));
                if (!response.isOk()) {
                    log.warn(
                            "Slack conversations.list returned ok=false: workspaceId={}, error={}",
                            workspaceId,
                            response.getError());
                    return channels;
                }
                if (response.getChannels() != null) {
                    response.getChannels().stream()
                            .map(SlackConversationInfo::from)
                            .forEach(channels::add);
                }
                cursor = response.getResponseMetadata() == null
                        ? null
                        : response.getResponseMetadata().getNextCursor();
                pages++;
            } while (cursor != null && !cursor.isBlank() && pages < CONVERSATIONS_LIST_MAX_PAGES);
            if (pages >= CONVERSATIONS_LIST_MAX_PAGES) {
                log.warn(
                        "Slack conversations.list pagination hit cap: workspaceId={}, pages={}, channels={}",
                        workspaceId,
                        pages,
                        channels.size());
            }
            return channels;
        } catch (ThrottleException | SlackApiException | IOException | ConnectionEndedException e) {
            log.warn(
                    "Slack conversations.list transport failure: workspaceId={}, collected={}, error={}",
                    workspaceId,
                    channels.size(),
                    e.getClass().getSimpleName());
            return channels;
        }
    }

    public Optional<SlackConversationInfo> lookupConversation(long workspaceId, String channelId) {
        MessageGrant connection = activeConnection(workspaceId, channelId);
        try {
            ConversationsInfoResponse response = read(
                    SlackBackoff.interactive(time),
                    connection,
                    channelId,
                    methods -> methods.conversationsInfo(
                            req -> req.channel(channelId).includeNumMembers(true)));
            if (!response.isOk()) {
                log.debug(
                        "Slack conversations.info returned ok=false: workspaceId={}, channelId={}, error={}",
                        workspaceId,
                        channelId,
                        response.getError());
                return Optional.empty();
            }
            return Optional.ofNullable(response.getChannel()).map(SlackConversationInfo::from);
        } catch (ThrottleException | SlackApiException | IOException e) {
            log.warn(
                    "Slack conversations.info transport failure: workspaceId={}, channelId={}, error={}",
                    workspaceId,
                    channelId,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /**
     * {@code conversations.info} with the failure mode preserved: the metadata refresher must distinguish a
     * DEFINITIVE "this channel is gone" ({@code channel_not_found}) from a transient transport problem — pausing a
     * healthy channel on a network blip would be a consent-state lie in the other direction.
     */
    public ConversationLookup lookupConversationDetailed(long workspaceId, String channelId) {
        return lookupConversationDetailed(workspaceId, channelId, ConnectionPurpose.WORK);
    }

    public ConversationLookup lookupConversationDetailed(
            long workspaceId, String channelId, ConnectionPurpose purpose) {
        try {
            var connection = access.find(workspaceId, purpose).orElse(null);
            if (connection == null) return new ConversationLookup.Unavailable(NO_CONNECTION);
            ConversationsInfoResponse response = callHonoringRateLimit(
                    SlackBackoff.interactive(time),
                    () -> calls.read(connection, methods -> methods.conversationsInfo(req -> req.channel(channelId))));
            if (!response.isOk()) {
                String error = response.getError() == null ? "unknown" : response.getError();
                return "channel_not_found".equals(error)
                        ? new ConversationLookup.NotFound(error)
                        : new ConversationLookup.Unavailable(error);
            }
            Conversation channel = response.getChannel();
            if (channel == null) {
                return new ConversationLookup.Unavailable("empty_response");
            }
            return new ConversationLookup.Found(SlackConversationInfo.from(channel));
        } catch (ConnectionEndedException e) {
            return new ConversationLookup.Unavailable(NO_CONNECTION);
        } catch (ThrottleException | SlackApiException | IOException e) {
            log.debug(
                    "Slack conversations.info transport failure: workspaceId={}, channelId={}, error={}",
                    workspaceId,
                    channelId,
                    e.getClass().getSimpleName());
            return new ConversationLookup.Unavailable("transport_failure");
        }
    }

    /** The three distinguishable outcomes of {@link #lookupConversationDetailed}. */
    public sealed interface ConversationLookup {
        record Found(SlackConversationInfo info) implements ConversationLookup {}

        /** Slack answered definitively: the channel no longer exists. */
        record NotFound(String slackError) implements ConversationLookup {}

        /** No definitive answer (transport failure, missing scope, no token) — callers must not act on this. */
        record Unavailable(String slackError) implements ConversationLookup {}
    }

    /**
     * One page of {@code conversations.history}, with each message's metadata. {@code oldest}/{@code latest} are
     * EXCLUSIVE Slack ts bounds (matching the forward-only "strictly after" invariant); results are newest-first and
     * contain thread parents only (replies live behind {@code conversations.replies}). Throws
     * {@link SlackSendException} on any failure so the sync can abandon the channel without advancing its watermark.
     */
    public HistoryPage fetchHistoryPage(
            MessageGrant connection,
            String channelId,
            String oldest,
            String latest,
            @Nullable String cursor,
            int limit) {
        long workspaceId = connection.workspaceId();
        try {
            var response = read(
                    SlackBackoff.history(time),
                    connection,
                    channelId,
                    methods -> methods.conversationsHistory(req -> req.channel(channelId)
                            .oldest(oldest)
                            .latest(latest)
                            .inclusive(true)
                            .cursor(cursor == null || cursor.isBlank() ? null : cursor)
                            .includeAllMetadata(true)
                            .limit(limit)));
            if (!response.isOk()) {
                throw new SlackSendException(
                        workspaceId, channelId, response.getError() == null ? "unknown" : response.getError());
            }
            return HistoryPage.of(
                    workspaceId,
                    channelId,
                    response.getMessages(),
                    response.isHasMore(),
                    response.getResponseMetadata());
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, channelId, e);
        }
    }

    /**
     * One page of {@code conversations.replies} for a thread with a detected reply gap. Same contract as
     * {@link #fetchHistoryPage}; the parent message is included by Slack and must be filtered by the caller.
     */
    public HistoryPage fetchRepliesPage(
            MessageGrant connection,
            String channelId,
            String threadTs,
            String oldest,
            @Nullable String cursor,
            int limit) {
        long workspaceId = connection.workspaceId();
        try {
            var response = read(
                    SlackBackoff.history(time),
                    connection,
                    channelId,
                    methods -> methods.conversationsReplies(req -> req.channel(channelId)
                            .ts(threadTs)
                            .oldest(oldest)
                            .cursor(cursor == null || cursor.isBlank() ? null : cursor)
                            .limit(limit)));
            if (!response.isOk()) {
                throw new SlackSendException(
                        workspaceId, channelId, response.getError() == null ? "unknown" : response.getError());
            }
            return HistoryPage.of(
                    workspaceId,
                    channelId,
                    response.getMessages(),
                    response.isHasMore(),
                    response.getResponseMetadata());
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, channelId, e);
        }
    }

    /**
     * One page of {@code conversations.members}: the people who are in the channel now. Throws
     * {@link SlackSendException} on any failure, so a caller that needs the whole list reads nothing instead of
     * guessing.
     */
    public MemberPage fetchMemberPage(MessageGrant connection, String channelId, @Nullable String cursor, int limit) {
        return memberPage(connection, channelId, cursor, limit, SlackBackoff.history(time));
    }

    /** Opening evidence cannot wait for a background sync's rate limit budget. */
    MemberPage memberPageOnce(MessageGrant connection, String channelId, @Nullable String cursor, int limit) {
        return memberPage(connection, channelId, cursor, limit, null);
    }

    private MemberPage memberPage(
            MessageGrant connection,
            String channelId,
            @Nullable String cursor,
            int limit,
            @Nullable SlackBackoff budget) {
        long workspaceId = connection.workspaceId();
        var form = new FormBody.Builder().add("channel", channelId).add("limit", Integer.toString(limit));
        if (cursor != null && !cursor.isBlank()) form.add("cursor", cursor);
        var call = membershipRequest("conversations.members", form);
        try {
            var response =
                    budget == null ? readOnce(connection, channelId, call) : read(budget, connection, channelId, call);
            if (!BooleanNode.TRUE.equals(response.path("ok"))) {
                throw new SlackSendException(
                        workspaceId, channelId, response.path("error").asString("unknown"));
            }
            var entries = response.path("members");
            var next = response.path("response_metadata").path("next_cursor");
            if (!entries.isArray() || (!next.isMissingNode() && !next.isString())) {
                throw new SlackSendException(workspaceId, channelId, "invalid_member_page");
            }
            var members = new ArrayList<String>();
            for (var entry : entries) {
                if (!entry.isString() || entry.asString().isBlank())
                    throw new SlackSendException(workspaceId, channelId, "invalid_member_page");
                members.add(entry.asString());
            }
            String more = next.asString("");
            return new MemberPage(members, more.isBlank() ? null : more);
        } catch (ThrottleException | SlackApiException | IOException | JacksonException e) {
            throw failure(workspaceId, channelId, e);
        }
    }

    /** One page of a channel's current members (Slack user IDs); the cursor is null on the last page. */
    public record MemberPage(List<String> members, @Nullable String nextCursor) {}

    /** One inclusive page for restore. A rate limit ends the read so it can be attempted again from the start. */
    public HistoryPage deliveryPage(
            long workspaceId, SlackConversation target, MessageGrant connection, @Nullable String cursor) {
        String channel = target.channel();
        try {
            String thread = target.threadTs();
            if (thread == null) {
                var response = readOnce(
                        connection,
                        channel,
                        methods -> methods.conversationsHistory(req -> req.channel(channel)
                                .oldest(target.oldestTs())
                                .latest(target.latestTs())
                                .cursor(cursor)
                                .inclusive(true)
                                .includeAllMetadata(true)
                                .limit(HISTORY_MATCH_LIMIT)));
                return deliveryPage(
                        workspaceId,
                        channel,
                        response.isOk(),
                        response.getError(),
                        response.getMessages(),
                        response.isHasMore(),
                        response.getResponseMetadata());
            }
            var response = readOnce(
                    connection,
                    channel,
                    methods -> methods.conversationsReplies(req -> req.channel(channel)
                            .ts(thread)
                            .oldest(target.oldestTs())
                            .latest(target.latestTs())
                            .cursor(cursor)
                            .inclusive(true)
                            .includeAllMetadata(true)
                            .limit(HISTORY_MATCH_LIMIT)));
            return deliveryPage(
                    workspaceId,
                    channel,
                    response.isOk(),
                    response.getError(),
                    response.getMessages(),
                    response.isHasMore(),
                    response.getResponseMetadata());
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, channel, e);
        }
    }

    /** Finds the bot's existing DM with this user without opening one. */
    public Optional<String> findDeliveryDm(long workspaceId, String team, String user, MessageGrant connection) {
        var cursors = new HashSet<String>();
        String cursor = null;
        try {
            do {
                String pageCursor = cursor;
                var response = readOnce(
                        connection,
                        user,
                        methods -> methods.usersConversations(req -> req.teamId(team)
                                .user(user)
                                .types(List.of(ConversationType.IM))
                                .cursor(pageCursor)
                                .limit(CONVERSATIONS_LIST_PAGE_SIZE)));
                if (!response.isOk())
                    throw new SlackSendException(
                            workspaceId, user, Objects.requireNonNullElse(response.getError(), "unknown"));
                var channels = response.getChannels();
                if (channels == null) throw new SlackSendException(workspaceId, user, "history_truncated");
                for (Conversation channel : channels) {
                    String id = channel.getId();
                    if (channel.getUser() == null || id == null || !id.startsWith("D"))
                        throw new SlackSendException(workspaceId, user, "history_truncated");
                    if (user.equals(channel.getUser())) return Optional.of(id);
                }
                var metadata = response.getResponseMetadata();
                cursor = metadata == null ? null : metadata.getNextCursor();
                if (cursor != null && !cursor.isBlank() && !cursors.add(cursor))
                    throw new SlackSendException(workspaceId, user, "history_truncated");
            } while (cursor != null && !cursor.isBlank());
            return Optional.empty();
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, user, e);
        }
    }

    /** Reads the creation time with the same installation that read the history. */
    public Optional<Instant> deliveryConversationCreatedAt(long workspaceId, String channel, MessageGrant connection) {
        try {
            var response =
                    readOnce(connection, channel, methods -> methods.conversationsInfo(req -> req.channel(channel)));
            if (!response.isOk())
                throw new SlackSendException(
                        workspaceId, channel, Objects.requireNonNullElse(response.getError(), "unknown"));
            var info = response.getChannel();
            if (info == null || !channel.equals(info.getId())) return Optional.empty();
            Integer created = info.getCreated();
            return created == null || created <= 0 ? Optional.empty() : Optional.of(Instant.ofEpochSecond(created));
        } catch (ThrottleException | SlackApiException | IOException e) {
            throw failure(workspaceId, channel, e);
        }
    }

    private static HistoryPage deliveryPage(
            long workspaceId,
            String channel,
            boolean ok,
            @Nullable String error,
            @Nullable List<Message> messages,
            boolean more,
            @Nullable ResponseMetadata metadata) {
        if (!ok) throw new SlackSendException(workspaceId, channel, Objects.requireNonNullElse(error, "unknown"));
        if (messages == null) throw new SlackSendException(workspaceId, channel, "history_truncated");
        return HistoryPage.of(workspaceId, channel, messages, more, metadata);
    }

    /** One page of channel history/replies: the raw SDK messages plus the pagination cursor (null when exhausted). */
    public record HistoryPage(
            List<Message> messages, @Nullable String nextCursor) {

        /** A page as Slack answered it. More to read without a cursor is a truncated read, never the end. */
        static HistoryPage of(
                long workspaceId,
                String channelId,
                @Nullable List<Message> messages,
                boolean hasMore,
                @Nullable ResponseMetadata metadata) {
            List<Message> read = messages == null ? List.of() : messages;
            String cursor = metadata == null ? null : metadata.getNextCursor();
            if (cursor != null && !cursor.isBlank()) {
                return new HistoryPage(read, cursor);
            }
            if (hasMore) {
                throw new SlackSendException(workspaceId, channelId, "history_truncated");
            }
            return new HistoryPage(read, null);
        }
    }

    public void joinPublicChannel(long workspaceId, String channelId) {
        send(
                workspaceId,
                channelId,
                () -> access.find(workspaceId),
                methods -> methods.conversationsJoin(req -> req.channel(channelId)));
    }

    public record SlackConversationInfo(
            String channelId, String channelName, boolean privateChannel, boolean member, boolean archived) {
        private static SlackConversationInfo from(Conversation conversation) {
            return new SlackConversationInfo(
                    conversation.getId(),
                    conversation.getName() == null || conversation.getName().isBlank()
                            ? conversation.getId()
                            : conversation.getName(),
                    conversation.isPrivate(),
                    conversation.isMember(),
                    conversation.isArchived());
        }
    }

    /** A synchronous Slack Web API call that may throw the SDK's checked failures. */
    @FunctionalInterface
    private interface SlackCall<T> {
        T call() throws SlackApiException, IOException;
    }

    /**
     * Runs a call within {@code budget}. A limited call is tried again when the budget has waited Slack's whole wait
     * ({@link SlackBackoff#awaitRetry}). A limit that the budget refuses and any other failure propagate unchanged, so the
     * caller's error handling is preserved.
     */
    private static <T> T callHonoringRateLimit(SlackBackoff budget, SlackCall<T> call)
            throws SlackApiException, IOException {
        while (true) {
            try {
                return call.call();
            } catch (ThrottleException limited) {
                if (!budget.awaitRetry(limited.until())) throw limited;
            }
        }
    }

    private MessageGrant activeConnection(long workspaceId, String channel) {
        return access.find(workspaceId).orElseThrow(() -> new SlackSendException(workspaceId, channel, NO_CONNECTION));
    }

    private <T> T read(SlackBackoff budget, MessageGrant connection, String channel, Call<T> call)
            throws SlackApiException, IOException {
        return callHonoringRateLimit(budget, () -> readOnce(connection, channel, call));
    }

    /** A limit ends this read. A restore then begins it again from the start. */
    private <T> T readOnce(MessageGrant connection, String channel, Call<T> call)
            throws SlackApiException, IOException {
        try {
            return calls.read(connection, call);
        } catch (ConnectionEndedException ended) {
            throw new SlackSendException(connection.workspaceId(), channel, NO_CONNECTION, ended);
        }
    }
}
