package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.slack.api.methods.MethodsClient;
import com.slack.api.methods.SlackApiException;
import com.slack.api.methods.SlackApiTextResponse;
import com.slack.api.methods.request.chat.ChatDeleteRequest;
import com.slack.api.methods.response.chat.ChatDeleteResponse;
import com.slack.api.methods.response.chat.ChatPostMessageResponse;
import com.slack.api.methods.response.conversations.ConversationsHistoryResponse;
import com.slack.api.methods.response.conversations.ConversationsInfoResponse;
import com.slack.api.model.Conversation;
import com.slack.api.model.Message;
import com.slack.api.model.ResponseMetadata;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.jspecify.annotations.Nullable;

/** The real gateway to Slack on one asker's direct message. The test says what Slack holds there and what it refuses. */
final class SlackDm {
    /** The time of the post that Slack accepts. */
    static final String POSTED = "101.000001";

    static final String READ = "conversationsHistory";
    static final String POST = "chatPostMessage";
    static final String DELETE = "chatDelete";

    private static final String BOT = "UBOT";

    private final Route route;
    private final List<Message> messages = new ArrayList<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private boolean more;
    private @Nullable Refusal reads;
    private @Nullable Refusal writes;

    /** Slack's error, or the wait that a rate limit asks for. */
    private record Refusal(@Nullable String error, @Nullable Duration pause) {}

    /** The direct message holds the asker's question. */
    SlackDm(Route route) {
        this.route = route;
        messages.add(message(route.nativeAskerId(), route.sourceTs()));
    }

    void holdsPost(String deliveryKey, String ts) {
        var post = message(BOT, ts);
        post.setMetadata(Message.Metadata.builder()
                .eventType(DeliveryKeys.SLACK_EVENT_TYPE)
                .eventPayload(
                        new DeliveryKeys.SlackPayload(DeliveryKeys.SlackKind.RECEIPT, deliveryKey, List.of(), null)
                                .toMetadata())
                .build());
        messages.add(post);
    }

    /** Slack always has one more page, so no read proves that a post is absent. */
    void neverEnds() {
        more = true;
    }

    void refusesReads(String error) {
        reads = new Refusal(error, null);
    }

    /** Hephaestus waits in this thread when the wait fits its budget, so a test names a longer one. */
    void limitsReads(Duration wait) {
        reads = new Refusal(null, wait);
    }

    void refusesWrites(String error) {
        writes = new Refusal(error, null);
    }

    /** As {@link #limitsReads}, for a post and a delete. */
    void limitsWrites(Duration wait) {
        writes = new Refusal(null, wait);
    }

    /** How many requests of this method Slack got. */
    long requests(String method) {
        return requests.stream().filter(method::equals).count();
    }

    /** The methods that Slack was asked for. */
    List<String> requests() {
        return List.copyOf(requests);
    }

    SlackMessageService messages() {
        MessageRequests access = mock();
        when(access.findWithBot(eq(route.workspaceId()), eq(route.connectionId()), eq(route.teamId()), any()))
                .thenAnswer(call -> Optional.of(new MessageGrant(
                        route.workspaceId(),
                        route.connectionId(),
                        route.teamId(),
                        1L,
                        call.<ConnectionPurpose>getArgument(3),
                        BOT)));
        return new SlackMessageService(
                access, new Calls(), EgressGuards.open(), new SlackMetrics(new SimpleMeterRegistry()));
    }

    private Object answer(String method, Object[] arguments) {
        requests.add(method);
        return switch (method) {
            case "runPostForm" -> member();
            case "conversationsInfo" -> {
                var dm = new Conversation();
                dm.setId(route.channelId());
                dm.setIm(true);
                dm.setUser(route.nativeAskerId());
                var info = new ConversationsInfoResponse();
                info.setChannel(dm);
                yield answered(info, null);
            }
            case READ -> {
                var history = new ConversationsHistoryResponse();
                history.setMessages(List.copyOf(messages));
                history.setHasMore(more);
                if (more) {
                    var next = new ResponseMetadata();
                    next.setNextCursor("next");
                    history.setResponseMetadata(next);
                }
                yield answered(history, reads);
            }
            case POST -> {
                var post = new ChatPostMessageResponse();
                post.setChannel(route.channelId());
                post.setTs(POSTED);
                post.setMessage(message(BOT, POSTED));
                yield answered(post, writes);
            }
            case DELETE -> {
                var deleted = new ChatDeleteResponse();
                deleted.setChannel(route.channelId());
                deleted.setTs(((ChatDeleteRequest) arguments[0]).getTs());
                yield answered(deleted, writes);
            }
            default -> throw new IllegalStateException("Slack has no answer to " + method);
        };
    }

    private static <T extends SlackApiTextResponse> T answered(T response, @Nullable Refusal refusal) {
        response.setOk(refusal == null);
        if (refusal != null) {
            Duration pause = refusal.pause();
            if (pause != null) throw new ThrottleException(Instant.now().plus(pause));
            response.setError(refusal.error());
        }
        return response;
    }

    /** The asker as a full member of the team. The gateway reads this answer as it left Slack. */
    private Response member() {
        String user = """
                {"ok":true,"user":{"id":"%s","team_id":"%s","is_restricted":false,"is_ultra_restricted":false,
                "is_bot":false,"is_app_user":false}}
                """.formatted(route.nativeAskerId(), route.teamId());
        return new Response.Builder()
                .request(new Request.Builder().url("https://slack.example").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(ResponseBody.create(user, MediaType.get("application/json")))
                .build();
    }

    private static Message message(String author, String ts) {
        var message = new Message();
        message.setUser(author);
        message.setTs(ts);
        return message;
    }

    /** The calls of the route's connection, in this process. A write asks for its admission first, as in the client. */
    private final class Calls implements SlackCalls {
        private final MethodsClient slack =
                mock(MethodsClient.class, call -> answer(call.getMethod().getName(), call.getArguments()));

        @Override
        public boolean isUsable(MessageGrant grant) {
            return true;
        }

        @Override
        public <T> T read(MessageGrant grant, Call<T> call) throws SlackApiException, IOException {
            return call.on(slack);
        }

        @Override
        public <T> T send(MessageGrant grant, Call<T> call) {
            throw new IllegalStateException("A mentor effect is written under its admission only");
        }

        @Override
        public <T> T sendAdmitted(MessageGrant grant, BooleanSupplier admit, Call<T> call)
                throws SlackApiException, IOException {
            if (!admit.getAsBoolean()) throw new NotAdmitted();
            return call.on(slack);
        }

        @Override
        public Optional<RateLimitSnapshot> latestLimit(String teamId) {
            return Optional.empty();
        }
    }
}
