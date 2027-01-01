package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.WritePermit;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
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
            Long pullRequestReviewId) {
        public boolean by(String account) {
            return user != null && Long.toString(user.id()).equals(account);
        }

        @Override
        public String toString() {
            return "GitHub message " + id;
        }
    }

    public Set<Read<?, ?>> reads() {
        return Set.of(MESSAGES);
    }

    @SuppressWarnings("unchecked")
    public <Q, R> R read(GitHubCalls.Access access, Read<Q, R> operation, Q request) {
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

    public static Location location(Conversation conversation, Message result) {
        return conversation
                .reactionsTo()
                .map(parent -> new Location("reaction:" + result.id(), parent))
                .orElseGet(() -> new Location(
                        conversation.prefix() + result.id(), conversation.repository() + "#" + conversation.number()));
    }
}
