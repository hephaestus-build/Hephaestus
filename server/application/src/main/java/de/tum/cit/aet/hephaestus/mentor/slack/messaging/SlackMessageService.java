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
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackAccess;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Bot;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Call;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Grant;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.NotAdmitted;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.NotConnected;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What Mentor reads and writes in Slack, through the workspace's connection ({@link SlackCalls}). Failures throw
 * {@link SlackSendException} carrying the Slack error code so callers can choose the HTTP mapping.
 */
@Service
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackMessageService implements CapabilityImplementation {

    private static final Logger log = LoggerFactory.getLogger(SlackMessageService.class);
    private static final JsonMapper MEMBERSHIP_JSON = JsonMapper.builder().build();
    private static final String NO_CONNECTION = "no_active_slack_connection";
    private static final int CONVERSATIONS_LIST_PAGE_SIZE = 200;
    private static final int CONVERSATIONS_LIST_MAX_PAGES = 20;

    /**
     * The smallest {@code conversations.history} or {@code conversations.replies} page any install gets: Slack's clamp
     * for distributed non-Marketplace apps. A self-hosted instance's own app gets more. The reconciler reads one page
     * from the question on. When Slack holds more than that page, a reply that the page does not show is not proved
     * absent ({@link Matches#more}).
     */
    private static final int HISTORY_MATCH_LIMIT = 15;

    private static final int RESTORE_HISTORY_MAX_PAGES = 20;

    private final SlackAccess access;
    private final SlackCalls calls;
    private final SlackRateLimitTracker rateLimitTracker;
    private final OutboundEgressGuard egressGuard;
    private final SlackMetrics metrics;
    private final SlackTime time;

    @Autowired
    public SlackMessageService(
            SlackAccess access,
            SlackCalls calls,
            SlackRateLimitTracker rateLimitTracker,
            OutboundEgressGuard egressGuard,
            SlackMetrics metrics) {
        this(access, calls, rateLimitTracker, egressGuard, metrics, SlackTime.SYSTEM);
    }

    /** @param time the time of the throttle budgets; a test passes virtual time, so no throttle wait takes real time */
    SlackMessageService(
            SlackAccess access,
            SlackCalls calls,
            SlackRateLimitTracker rateLimitTracker,
            OutboundEgressGuard egressGuard,
            SlackMetrics metrics,
            SlackTime time) {
        this.access = access;
        this.calls = calls;
        this.rateLimitTracker = rateLimitTracker;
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
        ChatPostMessageResponse response = admittedPost(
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
    public Optional<BoundRoute> bind(Route target) {
        if (target.transport() != Transport.SLACK
                || !target.channelId().startsWith("D")
                || SlackTs.toEpochMicros(target.sourceTs()) == null) {
            return Optional.empty();
        }
        return access.findBot(target.workspaceId(), target.connectionId(), target.teamId())
                .filter(bot -> calls.isUsable(bot.connection()))
                .map(bot -> new BoundRoute(target, bot));
    }

    /** Provider operations on the exact route, all through its one connection. */
    @OutboundEgressGateway
    public final class BoundRoute {
        private final Route target;
        private final Bot bot;

        private BoundRoute(Route target, Bot bot) {
            this.target = target;
            this.bot = bot;
        }

        public boolean observesAskerInDm() {
            if (!isCurrentFullMember(
                    target.workspaceId(),
                    target.teamId(),
                    target.nativeAskerId(),
                    () -> Optional.of(bot.connection()))) {
                return false;
            }
            String channelId = target.channelId();
            try {
                var response = read(
                        SlackBackoff.interactive(time, rateLimitTracker, target.workspaceId()),
                        bot.connection(),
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
            } catch (SlackApiException | IOException e) {
                throw new SlackSendException(target.workspaceId(), channelId, "transport_failure", e);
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
            var response = admittedPost(
                    workspace,
                    channel,
                    () -> Optional.of(bot.connection()),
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
            var response = admittedChange(
                    workspace,
                    channel,
                    () -> Optional.of(bot.connection()),
                    admit,
                    methods -> methods.chatDelete(request));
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
                            boolean possibleAuthor = author == null
                                    || author.isBlank()
                                    || bot.userId().equals(author);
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
                        return bot.userId().equals(message.getUser())
                                        && exactParent(message)
                                        && SlackTs.compare(message.getTs(), target.sourceTs()) > 0
                                ? Candidate.MATCH
                                : Candidate.INCOMPLETE;
                    },
                    maxPages);
        }

        private Matches readMatches(Function<Message, Candidate> matcher, int maxPages) {
            return readMessages(
                    bot.connection(),
                    false,
                    target.channelId(),
                    target.outboundParent(),
                    target.sourceTs(),
                    matcher,
                    maxPages);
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
            long workspaceId, String teamId, String channelId, String ts, BooleanSupplier admitAtSend) {
        var request = ChatDeleteRequest.builder().channel(channelId).ts(ts).build();
        admittedChange(
                workspaceId,
                channelId,
                () -> access.find(workspaceId, teamId, () -> true),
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
        admittedChange(
                workspaceId,
                channelId,
                () -> access.find(workspaceId, teamId, () -> true),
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
                channelId,
                slackUserId,
                new EphemeralMessage(blocks, fallback),
                () -> access.find(workspaceId));
    }

    public void sendEphemeralForTeam(
            long workspaceId,
            String teamId,
            String channelId,
            String slackUserId,
            EphemeralMessage message,
            BooleanSupplier eligible) {
        sendEphemeral(workspaceId, channelId, slackUserId, message, () -> access.find(workspaceId, teamId, eligible));
    }

    private void sendEphemeral(
            long workspaceId,
            String channelId,
            String slackUserId,
            EphemeralMessage message,
            Supplier<Optional<Grant>> connection) {
        ChatPostEphemeralRequest request = ChatPostEphemeralRequest.builder()
                .channel(channelId)
                .user(slackUserId)
                .blocks(message.blocks())
                .text(message.fallback())
                .build();
        send(workspaceId, channelId, connection, methods -> methods.chatPostEphemeral(request));
    }

    public record EphemeralMessage(List<LayoutBlock> blocks, String fallback) {}

    /** Whether the workspace has an active Slack connection whose bot token Hephaestus can use. */
    public boolean isConnected(long workspaceId) {
        return access.find(workspaceId).filter(calls::isUsable).isPresent();
    }

    /** The connection that is active now, for a loop over pages: a call after its end fails and sends nothing. */
    public Optional<Grant> connection(long workspaceId) {
        return access.find(workspaceId);
    }

    /** A write that waits for a limit within the interactive budget. Silent Mode is asked again before each attempt. */
    private <T extends SlackApiTextResponse> void send(
            long workspaceId, String channel, Supplier<Optional<Grant>> connection, Call<T> call) {
        write(
                workspaceId,
                channel,
                connection,
                grant -> callHonoringRateLimit(SlackBackoff.interactive(time, rateLimitTracker, workspaceId), () -> {
                    egressGuard.requireDeliveryAllowed("slack.write");
                    return calls.send(grant, call);
                }));
    }

    /**
     * A post that is sent once: a 429 returns to the caller, and holds back the next posts of the workspace. The outbox
     * also checks Silent Mode under its admission, after taking the source lock.
     */
    private <T extends SlackApiTextResponse> T admittedPost(
            long workspaceId,
            String channel,
            Supplier<Optional<Grant>> connection,
            BooleanSupplier admit,
            Call<T> call) {
        return write(workspaceId, channel, connection, grant -> {
            egressGuard.requireDeliveryAllowed("slack.write");
            Duration remaining = rateLimitTracker.remainingPostThrottle(workspaceId);
            if (remaining.isPositive()) {
                // The outbox stores retry delays in whole seconds. Round up to preserve the provider deadline.
                long seconds = remaining.plusSeconds(1).minusNanos(1).toSeconds();
                throw new SlackSendException(workspaceId, channel, "ratelimited", TimeUnit.SECONDS.toMillis(seconds));
            }
            try {
                return calls.sendAdmitted(grant, admit, call);
            } catch (SlackApiException e) {
                long retryAfterMs = SlackBackoff.retryAfterMillis(e.getResponse());
                if (retryAfterMs != SlackSendException.NOT_RATE_LIMITED) {
                    rateLimitTracker.recordPostThrottle(workspaceId, retryAfterMs);
                }
                throw e;
            }
        });
    }

    /** An update or a delete of an own message, sent once. A throttle of posts does not hold it back. */
    private <T extends SlackApiTextResponse> T admittedChange(
            long workspaceId,
            String channel,
            Supplier<Optional<Grant>> connection,
            BooleanSupplier admit,
            Call<T> call) {
        return write(workspaceId, channel, connection, grant -> {
            egressGuard.requireDeliveryAllowed("slack.write");
            return calls.sendAdmitted(grant, admit, call);
        });
    }

    @FunctionalInterface
    private interface Attempt<T> {
        T under(Grant grant) throws SlackApiException, IOException;
    }

    /** Silent Mode refuses a write before anything reads the connection, and again when the attempt asks. */
    private <T extends SlackApiTextResponse> T write(
            long workspaceId, String channel, Supplier<Optional<Grant>> connection, Attempt<T> attempt) {
        if (!egressGuard.deliveryAllowed("slack.write")) {
            throw new SlackSendException(workspaceId, channel, "silent_mode_engaged");
        }
        try {
            T response = attempt.under(connection.get().orElseThrow(NotConnected::new));
            if (!response.isOk()) {
                String error = response.getError();
                throw new SlackSendException(workspaceId, channel, error == null ? "unknown" : error);
            }
            return response;
        } catch (OutboundEgressSuppressedException e) {
            throw new SlackSendException(workspaceId, channel, "silent_mode_engaged", e);
        } catch (NotConnected e) {
            throw new SlackSendException(workspaceId, channel, NO_CONNECTION, e);
        } catch (SlackApiException e) {
            long retryAfterMs = SlackBackoff.retryAfterMillis(e.getResponse());
            if (retryAfterMs != SlackSendException.NOT_RATE_LIMITED) {
                throw new SlackSendException(workspaceId, channel, "ratelimited", retryAfterMs, e);
            }
            throw new SlackSendException(workspaceId, channel, "transport_failure", e);
        } catch (NotAdmitted e) {
            throw new SlackSendException(workspaceId, channel, "not_admitted", e);
        } catch (IOException e) {
            throw new SlackSendException(workspaceId, channel, "transport_failure", e);
        }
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
                false,
                channel,
                threadTs,
                oldest,
                message -> match.test(message) ? Candidate.MATCH : Candidate.IGNORE,
                maxPages);
    }

    /** Checks the original team's history without changing the connection's credential status. */
    public Matches readRestoreMessages(
            long workspaceId,
            String team,
            String channel,
            @Nullable String threadTs,
            String oldest,
            Predicate<Message> match) {
        var bot = access.findBot(workspaceId, team)
                .orElseThrow(() -> new SlackSendException(workspaceId, channel, NO_CONNECTION));
        return readMessages(
                bot.connection(),
                true,
                channel,
                threadTs,
                oldest,
                message -> {
                    if (!match.test(message)) return Candidate.IGNORE;
                    String author = message.getUser();
                    if (author == null) return Candidate.INCOMPLETE;
                    return bot.userId().equals(author) ? Candidate.MATCH : Candidate.IGNORE;
                },
                RESTORE_HISTORY_MAX_PAGES);
    }

    private enum Candidate {
        IGNORE,
        MATCH,
        INCOMPLETE
    }

    private Matches readMessages(
            Grant connection,
            boolean restore,
            String channel,
            @Nullable String threadTs,
            String oldest,
            Function<Message, Candidate> match,
            int maxPages) {
        if (maxPages < 1) throw new IllegalArgumentException("Readback needs at least one page");
        long workspaceId = connection.workspaceId();
        long deadline = time.nanoTime() + Duration.ofSeconds(30).toNanos();
        // Consent readback shares one short budget so a throttled later page leaves time for the write fence.
        var budget = maxPages == 1
                ? SlackBackoff.history(time, rateLimitTracker, workspaceId)
                : SlackBackoff.interactive(time, rateLimitTracker, workspaceId);
        String cursor = null;
        try {
            for (int page = 0; page < maxPages; page++) {
                String pageCursor = cursor;
                List<Message> messages;
                String error;
                boolean more;
                String nextCursor;
                if (threadTs == null) {
                    var r = readPage(
                            budget,
                            connection,
                            restore,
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
                    var r = readPage(
                            budget,
                            connection,
                            restore,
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
        } catch (SlackApiException e) {
            long retryAfterMs = SlackBackoff.retryAfterMillis(e.getResponse());
            if (retryAfterMs != SlackSendException.NOT_RATE_LIMITED)
                throw new SlackSendException(workspaceId, channel, "ratelimited", retryAfterMs, e);
            throw new SlackSendException(workspaceId, channel, "transport_failure", e);
        } catch (IOException e) {
            throw new SlackSendException(workspaceId, channel, "transport_failure", e);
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
            View view,
            @Nullable String homeViewHash,
            BooleanSupplier eligible) {
        try {
            send(
                    workspaceId,
                    slackUserId,
                    () -> access.find(workspaceId, teamId, eligible),
                    methods -> methods.viewsPublish(
                            req -> req.userId(slackUserId).view(view).hash(homeViewHash)));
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
            long workspaceId, String teamId, String subject, Supplier<Optional<Grant>> connection) {
        return currentFullMember(workspaceId, teamId, subject, connection, true).isPresent();
    }

    private Optional<JsonNode> currentFullMember(
            long workspaceId,
            String teamId,
            String subject,
            Supplier<Optional<Grant>> connection,
            boolean directMessage) {
        MembershipStatus status;
        @Nullable Throwable cause = null;
        Optional<JsonNode> member = Optional.empty();
        try {
            var active = connection.get().orElseThrow(NotConnected::new);
            var response = callHonoringRateLimit(
                    SlackBackoff.interactive(time, rateLimitTracker, workspaceId),
                    () -> readMembership(active, subject));
            status = SlackMembership.status(response, teamId, subject);
            if (status == MembershipStatus.CONFIRMED) member = Optional.of(response.path("user"));
        } catch (NotConnected | CredentialUnreadableException | MissingCredentialKeyException unavailable) {
            status = MembershipStatus.CREDENTIAL;
        } catch (SlackApiException unavailable) {
            var response = unavailable.getResponse();
            status = response != null && response.code() == 429
                    ? MembershipStatus.RATE_LIMITED
                    : MembershipStatus.PROVIDER;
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

    private JsonNode readMembership(Grant connection, String subject) throws IOException, SlackApiException {
        // The SDK's User type maps missing flags to false. Admission needs explicit values for the required flags.
        return calls.read(connection, methods -> {
            try (var response = methods.runPostForm(new FormBody.Builder().add("user", subject), "users.info")) {
                if (!response.isSuccessful()) throw new SlackApiException(response, "");
                var body = response.body();
                if (body == null) throw new IOException("Slack membership response has no body");
                return MEMBERSHIP_JSON.readTree(body.byteStream());
            }
        });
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
        Optional<Grant> connection = access.find(workspaceId);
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
                        SlackBackoff.interactive(time, rateLimitTracker, workspaceId),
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
        } catch (SlackApiException | IOException | NotConnected e) {
            log.warn(
                    "Slack conversations.list transport failure: workspaceId={}, collected={}, error={}",
                    workspaceId,
                    channels.size(),
                    e.getClass().getSimpleName());
            return channels;
        }
    }

    public Optional<SlackConversationInfo> lookupConversation(long workspaceId, String channelId) {
        Grant connection = activeConnection(workspaceId, channelId);
        try {
            ConversationsInfoResponse response = read(
                    SlackBackoff.interactive(time, rateLimitTracker, workspaceId),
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
        } catch (SlackApiException | IOException e) {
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
        try {
            var connection = access.find(workspaceId).orElseThrow(NotConnected::new);
            ConversationsInfoResponse response = callHonoringRateLimit(
                    SlackBackoff.interactive(time, rateLimitTracker, workspaceId),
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
        } catch (NotConnected e) {
            return new ConversationLookup.Unavailable(NO_CONNECTION);
        } catch (SlackApiException | IOException e) {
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
            Grant connection, String channelId, String oldest, String latest, @Nullable String cursor, int limit) {
        long workspaceId = connection.workspaceId();
        try {
            var response = read(
                    SlackBackoff.history(time, rateLimitTracker, workspaceId),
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
        } catch (SlackApiException | IOException e) {
            throw new SlackSendException(workspaceId, channelId, "transport_failure", e);
        }
    }

    /**
     * One page of {@code conversations.replies} for a thread with a detected reply gap. Same contract as
     * {@link #fetchHistoryPage}; the parent message is included by Slack and must be filtered by the caller.
     */
    public HistoryPage fetchRepliesPage(
            Grant connection, String channelId, String threadTs, String oldest, @Nullable String cursor, int limit) {
        long workspaceId = connection.workspaceId();
        try {
            var response = read(
                    SlackBackoff.history(time, rateLimitTracker, workspaceId),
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
        } catch (SlackApiException | IOException e) {
            throw new SlackSendException(workspaceId, channelId, "transport_failure", e);
        }
    }

    /**
     * One page of {@code conversations.members}: the people who are in the channel now. Throws
     * {@link SlackSendException} on any failure, so a caller that needs the whole list reads nothing instead of
     * guessing.
     */
    public MemberPage fetchMemberPage(Grant connection, String channelId, @Nullable String cursor, int limit) {
        long workspaceId = connection.workspaceId();
        try {
            var response = read(
                    SlackBackoff.history(time, rateLimitTracker, workspaceId),
                    connection,
                    channelId,
                    methods -> methods.conversationsMembers(req -> req.channel(channelId)
                            .cursor(cursor == null || cursor.isBlank() ? null : cursor)
                            .limit(limit)));
            if (!response.isOk()) {
                throw new SlackSendException(
                        workspaceId, channelId, response.getError() == null ? "unknown" : response.getError());
            }
            var metadata = response.getResponseMetadata();
            String next = metadata == null ? null : metadata.getNextCursor();
            return new MemberPage(
                    response.getMembers() == null ? List.of() : response.getMembers(),
                    next == null || next.isBlank() ? null : next);
        } catch (SlackApiException | IOException e) {
            throw new SlackSendException(workspaceId, channelId, "transport_failure", e);
        }
    }

    /** One page of a channel's current members (Slack user IDs); the cursor is null on the last page. */
    public record MemberPage(List<String> members, @Nullable String nextCursor) {}

    /** One inclusive page for restore. A rate limit ends the read so it can be attempted again from the start. */
    public HistoryPage deliveryPage(long workspaceId, SlackConversation target, Bot bot, @Nullable String cursor) {
        String channel = target.channel();
        try {
            String thread = target.threadTs();
            if (thread == null) {
                var response = readForRestore(
                        bot,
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
            var response = readForRestore(
                    bot,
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
        } catch (SlackApiException e) {
            throw deliveryReadFailure(workspaceId, channel, e);
        } catch (IOException e) {
            throw new SlackSendException(workspaceId, channel, "transport_failure", e);
        }
    }

    /** Finds the bot's existing DM with this user without opening one. */
    public Optional<String> findDeliveryDm(long workspaceId, String team, String user, Bot bot) {
        var cursors = new HashSet<String>();
        String cursor = null;
        try {
            do {
                String pageCursor = cursor;
                var response = readForRestore(
                        bot,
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
        } catch (SlackApiException e) {
            throw deliveryReadFailure(workspaceId, user, e);
        } catch (IOException e) {
            throw new SlackSendException(workspaceId, user, "transport_failure", e);
        }
    }

    /** Reads the creation time with the same installation that read the history. */
    public Optional<Instant> deliveryConversationCreatedAt(long workspaceId, String channel, Bot bot) {
        try {
            var response =
                    readForRestore(bot, channel, methods -> methods.conversationsInfo(req -> req.channel(channel)));
            if (!response.isOk())
                throw new SlackSendException(
                        workspaceId, channel, Objects.requireNonNullElse(response.getError(), "unknown"));
            var info = response.getChannel();
            if (info == null || !channel.equals(info.getId())) return Optional.empty();
            Integer created = info.getCreated();
            return created == null || created <= 0 ? Optional.empty() : Optional.of(Instant.ofEpochSecond(created));
        } catch (SlackApiException e) {
            throw deliveryReadFailure(workspaceId, channel, e);
        } catch (IOException e) {
            throw new SlackSendException(workspaceId, channel, "transport_failure", e);
        }
    }

    private static SlackSendException deliveryReadFailure(long workspaceId, String channel, SlackApiException e) {
        String reason = SlackBackoff.retryAfterMillis(e.getResponse()) != SlackSendException.NOT_RATE_LIMITED
                ? "ratelimited"
                : "transport_failure";
        return new SlackSendException(workspaceId, channel, reason, e);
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
     * Runs a synchronous Slack Web API call within {@code budget}. The SDK's synchronous {@code MethodsClient} surfaces
     * a 429 as a {@link SlackApiException} and does <em>not</em> retry it (only the async client throttles), so the
     * call is tried again here when the budget has waited Slack's whole {@code Retry-After}
     * ({@link SlackBackoff#awaitRetry}). A 429 that the budget refuses, any other {@link SlackApiException} and an
     * {@link IOException} propagate unchanged and are never tried again, so the caller's error handling is preserved.
     */
    private static <T> T callHonoringRateLimit(SlackBackoff budget, SlackCall<T> call)
            throws SlackApiException, IOException {
        while (true) {
            try {
                return call.call();
            } catch (SlackApiException e) {
                long retryAfterMs = SlackBackoff.retryAfterMillis(e.getResponse());
                if (retryAfterMs == SlackSendException.NOT_RATE_LIMITED || !budget.awaitRetry(retryAfterMs)) {
                    throw e;
                }
            }
        }
    }

    private Grant activeConnection(long workspaceId, String channel) {
        return access.find(workspaceId).orElseThrow(() -> new SlackSendException(workspaceId, channel, NO_CONNECTION));
    }

    private <T> T read(SlackBackoff budget, Grant connection, String channel, Call<T> call)
            throws SlackApiException, IOException {
        return readPage(budget, connection, false, channel, call);
    }

    /** A restore reads the same pages, but changes nothing about the connection. */
    private <T> T readPage(SlackBackoff budget, Grant connection, boolean restore, String channel, Call<T> call)
            throws SlackApiException, IOException {
        try {
            return callHonoringRateLimit(
                    budget, () -> restore ? calls.readForRestore(connection, call) : calls.read(connection, call));
        } catch (NotConnected ended) {
            throw new SlackSendException(connection.workspaceId(), channel, NO_CONNECTION, ended);
        }
    }

    private <T> T readForRestore(Bot bot, String channel, Call<T> call) throws SlackApiException, IOException {
        try {
            return calls.readForRestore(bot.connection(), call);
        } catch (NotConnected ended) {
            throw new SlackSendException(bot.connection().workspaceId(), channel, NO_CONNECTION, ended);
        }
    }
}
