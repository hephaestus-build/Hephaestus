package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.WritePermit;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

/** Review comments and issue comments have different ID spaces. Keep the namespace in each receipt. */
@Component
public class GitHubRequests {
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    public static final Read<Conversation, List<Message>> MESSAGES = new Read<>("github.messages");
    public static final Change<Write, Optional<Location>> COMMENT = new Change<>("github.comment");
    public static final Change<Write, Optional<Location>> REPLY = new Change<>("github.reply");
    public static final Change<Write, Optional<Location>> EDIT = new Change<>("github.edit");
    public static final Change<Write, Optional<Location>> REACT = new Change<>("github.react");
    public static final Change<Write, Optional<Location>> REMOVE = new Change<>("github.remove");
    public static final Read<Conversation, List<ReviewThread>> THREADS = new Read<>("github.threads");
    public static final Change<Resolution, Outcome> RESOLVE = new Change<>("github.resolve");
    public static final Change<Resolution, Outcome> REOPEN = new Change<>("github.reopen");

    /** GitHub names the thread of a comment, and who resolved it, only through GraphQL. */
    private static final String THREADS_DOCUMENT = """
            query ReviewThreads($owner: String!, $name: String!, $number: Int!, $after: String) {
                viewer { databaseId }
                repository(owner: $owner, name: $name) {
                    pullRequest(number: $number) {
                        reviewThreads(first: 100, after: $after) {
                            pageInfo { hasNextPage endCursor }
                            nodes {
                                id isResolved resolvedBy { databaseId }
                                comments(first: 1) { nodes { fullDatabaseId viewerDidAuthor } }
                            }
                        }
                    }
                }
            }
            """;

    /**
     * @param own whether the app wrote the first comment
     * @param resolvedByApp whether GitHub names the app as the one who resolved the thread
     */
    public record ReviewThread(String id, long firstComment, boolean resolved, boolean own, boolean resolvedByApp) {}

    public record Resolution(String thread, WritePermit permit) {
        public Resolution {
            Objects.requireNonNull(permit);
        }
    }

    public enum Outcome {
        CONFIRMED,
        REFUSED,
        UNKNOWN
    }

    public record Conversation(String repository, int number, boolean review, Optional<String> reactionsTo) {
        public Conversation {
            if (!repository.matches("[a-zA-Z0-9_-]+/[a-zA-Z0-9._-]+")
                    || repository.endsWith("/..")
                    || repository.endsWith("/.")
                    || number <= 0) throw new IllegalArgumentException("Invalid GitHub repository or issue number");
        }

        public String prefix() {
            return review ? "review:" : "issue:";
        }

        String comments() {
            return base() + "/" + number + "/comments";
        }

        private String base() {
            return "/repos/" + repository + (review ? "/pulls" : "/issues");
        }

        String message(String id) {
            return base() + "/comments/" + numberOf(id, prefix());
        }

        private static long numberOf(String id, String prefix) {
            if (!id.startsWith(prefix)) throw new IllegalArgumentException("Wrong GitHub message type");
            long value = Long.parseLong(id.substring(prefix.length()));
            if (value <= 0) throw new IllegalArgumentException("Invalid GitHub message ID");
            return value;
        }

        String list() {
            return reactionsTo.map(id -> message(id) + "/reactions").orElseGet(this::comments);
        }
    }

    /** The body and path have already been selected by the action. The transport chooses the endpoint. */
    public record Write(
            Conversation conversation, Optional<String> message, Map<String, Object> fields, WritePermit permit) {
        public Write {
            Objects.requireNonNull(permit);
            fields = Map.copyOf(fields);
        }

        @Override
        public String toString() {
            return "GitHub write";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Author(long id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            long id,
            @Nullable Author user,
            @Nullable String body,
            @Nullable String content,
            @JsonProperty("in_reply_to_id") @Nullable Long parent,
            @JsonProperty("created_at") @Nullable Instant createdAt,

            @JsonProperty("pull_request_review_id") @Nullable
            Long pullRequestReviewId,

            @Nullable String path,
            @Nullable Integer line,
            @JsonProperty("start_line") @Nullable Integer startLine,
            @JsonProperty("original_line") @Nullable Integer originalLine,
            @JsonProperty("original_start_line") @Nullable Integer originalStartLine,
            @Nullable String side,
            @JsonProperty("commit_id") @Nullable String commit,
            @JsonProperty("original_commit_id") @Nullable String originalCommit) {
        /** A message that is about no line of a file. */
        public Message(
                long id,
                @Nullable Author user,
                @Nullable String body,
                @Nullable String content,
                @Nullable Long parent,
                @Nullable Instant createdAt,
                @Nullable Long pullRequestReviewId) {
            this(
                    id,
                    user,
                    body,
                    content,
                    parent,
                    createdAt,
                    pullRequestReviewId,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }

        public boolean by(String account) {
            return user != null && Long.toString(user.id()).equals(account);
        }

        @Override
        public String toString() {
            return "GitHub message " + id;
        }
    }

    public Set<Read<?, ?>> reads() {
        return Set.of(MESSAGES, THREADS);
    }

    @SuppressWarnings("unchecked")
    public <Q, R> R read(GitHubCalls.Access access, Read<Q, R> operation, Q request) {
        if (operation == THREADS && request instanceof Conversation pull) return (R) threads(access, pull);
        if (operation != MESSAGES || !(request instanceof Conversation conversation))
            throw new IllegalArgumentException("Unregistered GitHub read");
        var result = new ArrayList<Message>();
        for (int page = 1; page <= 100; page++) {
            var messages = Objects.requireNonNull(
                    access.read(TIMEOUT, Message[].class, conversation.list() + "?per_page=100&page={page}", page)
                            .getBody());
            result.addAll(List.of(messages));
            if (messages.length < 100) return (R) List.copyOf(result);
        }
        throw new IllegalStateException("GitHub did not return the complete conversation");
    }

    @SuppressWarnings("unchecked")
    public <Q, R> R change(GitHubCalls.Access access, Change<Q, R> operation, Q request) {
        if ((operation == RESOLVE || operation == REOPEN) && request instanceof Resolution resolution)
            return (R) resolve(access, operation, resolution);
        if (!(request instanceof Write write)) throw new IllegalArgumentException("Invalid GitHub write");
        var target = write.conversation();
        String path;
        HttpMethod method = HttpMethod.POST;
        if (operation == COMMENT) path = target.comments();
        else if (operation == REPLY)
            path = target.review()
                    ? target.comments() + "/"
                            + Conversation.numberOf(write.message().orElseThrow(), target.prefix()) + "/replies"
                    : target.comments();
        else if (operation == EDIT) {
            path = target.message(write.message().orElseThrow());
            method = HttpMethod.PATCH;
        } else if (operation == REACT && target.reactionsTo().isPresent()) path = target.list();
        else if (operation == REMOVE) {
            String id = write.message().orElseThrow();
            path = target.reactionsTo().isPresent()
                    ? target.list() + "/" + Conversation.numberOf(id, "reaction:")
                    : target.message(id);
            write.permit().send(access, TIMEOUT, operation, HttpMethod.DELETE, null, Void.class, path);
            return (R) Optional.empty();
        } else throw new IllegalArgumentException("Unregistered GitHub change");
        var result = write.permit()
                .send(access, TIMEOUT, operation, method, write.fields(), Message.class, path)
                .getBody();
        return (R) (result == null || result.id() <= 0 ? Optional.empty() : Optional.of(location(target, result)));
    }

    private static List<ReviewThread> threads(GitHubCalls.Access access, Conversation pull) {
        var client = access.graphQl(TIMEOUT);
        int slash = pull.repository().indexOf('/');
        var variables = new HashMap<String, @Nullable Object>();
        variables.put("owner", pull.repository().substring(0, slash));
        variables.put("name", pull.repository().substring(slash + 1));
        variables.put("number", pull.number());
        var result = new ArrayList<ReviewThread>();
        for (int page = 0; page < 50; page++) {
            var response = client.document(THREADS_DOCUMENT)
                    .variables(variables)
                    .execute()
                    .block();
            if (response == null
                    || !response.getErrors().isEmpty()
                    || !(response.field("repository.pullRequest.reviewThreads").getValue() instanceof Map<?, ?> found)
                    || !(found.get("nodes") instanceof List<?> nodes)
                    || !(found.get("pageInfo") instanceof Map<?, ?> info)) break;
            Object app = response.field("viewer.databaseId").getValue();
            for (var node : nodes) thread(node, app).ifPresent(result::add);
            if (Boolean.FALSE.equals(info.get("hasNextPage"))) return List.copyOf(result);
            if (!(info.get("endCursor") instanceof String after)) break;
            variables.put("after", after);
        }
        throw new IllegalStateException("GitHub did not return the complete list of threads");
    }

    private static Optional<ReviewThread> thread(@Nullable Object node, @Nullable Object app) {
        // A thread whose comments are all deleted has no first comment.
        if (!(node instanceof Map<?, ?> thread)
                || !(thread.get("id") instanceof String id)
                || !(thread.get("isResolved") instanceof Boolean resolved)
                || !(thread.get("comments") instanceof Map<?, ?> comments)
                || !(comments.get("nodes") instanceof List<?> nodes)
                || nodes.isEmpty()
                || !(nodes.getFirst() instanceof Map<?, ?> first)
                || first.get("fullDatabaseId") == null) return Optional.empty();
        Object resolver = thread.get("resolvedBy") instanceof Map<?, ?> account ? account.get("databaseId") : null;
        return Optional.of(new ReviewThread(
                id,
                Long.parseLong(String.valueOf(first.get("fullDatabaseId"))),
                resolved,
                Boolean.TRUE.equals(first.get("viewerDidAuthor")),
                app != null && resolver != null && String.valueOf(app).equals(String.valueOf(resolver))));
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The refusal is the cause of the failure, not a new exception.
    private static Outcome resolve(GitHubCalls.Access access, Change<?, ?> operation, Resolution request) {
        String mutation = operation == RESOLVE ? "resolveReviewThread" : "unresolveReviewThread";
        var refusal = new AtomicReference<@Nullable RuntimeException>();
        ProviderWriteGuard guard = _ -> {
            try {
                request.permit().admit(operation);
            } catch (RuntimeException refused) {
                refusal.set(refused);
                throw refused;
            }
        };
        ClientGraphQlResponse response;
        try {
            response = access.graphQl(TIMEOUT, guard)
                    .document("mutation ReviewThread($id: ID!) { " + mutation
                            + "(input: {threadId: $id}) { thread { id } } }")
                    .variable("id", request.thread())
                    .execute()
                    .block();
        } catch (GraphQlTransportException failure) {
            // The client reports a refusal by the guard as a failed transport. The writer must see the refusal itself.
            var refused = refusal.get();
            if (refused != null) throw refused;
            throw failure;
        }
        if (response == null) return Outcome.UNKNOWN;
        if (request.thread().equals(response.field(mutation + ".thread.id").getValue())) return Outcome.CONFIRMED;
        return !response.getErrors().isEmpty() && response.field(mutation).getValue() == null
                ? Outcome.REFUSED
                : Outcome.UNKNOWN;
    }

    public static Location location(Conversation conversation, Message result) {
        return conversation
                .reactionsTo()
                .map(parent -> new Location("reaction:" + result.id(), parent))
                .orElseGet(() -> new Location(
                        conversation.prefix() + result.id(), conversation.repository() + "#" + conversation.number()));
    }
}
