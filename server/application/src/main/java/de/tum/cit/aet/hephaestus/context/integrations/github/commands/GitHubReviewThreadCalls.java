package de.tum.cit.aet.hephaestus.context.integrations.github.commands;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.RepositoryActions;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The calls of the actions that a session proposes on a review thread of a pull request. A comment is named by the id
 * that GitHub shows in its link, and a thread by the id of its first comment. Comments go through the REST API, because
 * its status says whether GitHub refused a write. GitHub resolves a thread, and says what the app itself wrote or added,
 * only through GraphQL.
 */
@Component
@OutboundEgressGateway
@RequiredArgsConstructor
class GitHubReviewThreadCalls {
    /** The reactions of GitHub, in the names of its GraphQL API in lower case. */
    static final List<String> REACTIONS =
            List.of("thumbs_up", "thumbs_down", "laugh", "hooray", "confused", "heart", "rocket", "eyes");

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    /** A pull request with more threads, or a thread with more comments, is not read to its end. */
    private static final int MOST_PAGES = 50;

    private static final Pattern COMMENT_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final String COMMENT = "/repos/{owner}/{repo}/pulls/comments/{comment}";

    private static final String THREADS = """
            query ActionThreads($owner: String!, $name: String!, $number: Int!, $after: String) {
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
    private static final String COMMENTS = """
            query ActionComments($id: ID!, $after: String) {
                node(id: $id) {
                    ... on PullRequestReviewThread {
                        comments(first: 100, after: $after) {
                            pageInfo { hasNextPage endCursor }
                            nodes { fullDatabaseId body viewerDidAuthor }
                        }
                    }
                }
            }
            """;
    private static final String REACTED = """
            query ActionReactions($id: ID!) {
                node(id: $id) { ... on PullRequestReviewComment { reactionGroups { content viewerHasReacted } } }
            }
            """;

    private final GitHubCalls gitHub;
    private final RepositoryActions actions;
    private final OutboundEgressGuard egress;

    /** One pull request, at the present path of its repository. */
    record PullRequest(long workspaceId, long connectionId, String owner, String name, int number) {
        static PullRequest at(ActionPerformer.Target target, String repository, int number) {
            int slash = repository.indexOf('/');
            return new PullRequest(
                    target.workspaceId(),
                    target.connectionId(),
                    repository.substring(0, slash),
                    repository.substring(slash + 1),
                    number);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Comment(
            @Nullable Long id,
            @JsonProperty("node_id") @Nullable String nodeId,
            @Nullable String body) {}

    /**
     * @param own whether the app wrote the first comment
     * @param resolvedByApp whether GitHub names the app as the one who resolved the thread
     */
    record ReviewThread(String id, boolean resolved, boolean own, boolean resolvedByApp) {}

    ActionPerformer performer(RepositoryActions.Write<PullRequest> write, RepositoryActions.Read<PullRequest> read) {
        return actions.performer(IntegrationKind.GITHUB, PullRequest::at, write, read);
    }

    private GitHubCalls.Access access(PullRequest work) {
        return gitHub.ofWorkspace(work.workspaceId(), work.connectionId());
    }

    /** A workspace that is suspended meanwhile still learns what became of a write that started. */
    private GitHubCalls.Access readBack(PullRequest work) {
        return gitHub.ofWorkspace(work.workspaceId(), work.connectionId(), ConnectionPurpose.STARTED_WRITE);
    }

    // --- Comments ---

    Performed reply(PullRequest work, Call call) {
        String to = call.input("to");
        if (!COMMENT_ID.matcher(to).matches()) return new Performed.Refused("The id of the comment is not valid.");
        var written = access(work)
                .send(
                        TIMEOUT,
                        operation -> egress.requireDeliveryAllowed(operation),
                        "github.action-reply",
                        HttpMethod.POST,
                        Map.of(
                                "body",
                                RepositoryActions.body(call.input("text"), List.of(call.key()), call.record("text"))),
                        Comment.class,
                        "/repos/{owner}/{repo}/pulls/{number}/comments/{comment}/replies",
                        work.owner(),
                        work.name(),
                        work.number(),
                        to)
                .getBody();
        return written == null || written.id() == null
                ? new Performed.Unknown()
                : new Performed.Done(written.id().toString());
    }

    /** A person can delete the reply, so a read that does not find it proves nothing about the write. */
    Found findReply(PullRequest work, Call call) {
        var access = readBack(work);
        var thread = thread(access, work, call.input("to"));
        if (thread == null) return new Found.Absent();
        String reply = firstOf(
                access,
                COMMENTS,
                Map.of("id", thread.id()),
                "node.comments",
                (comment, _) -> Boolean.TRUE.equals(comment.get("viewerDidAuthor"))
                                && comment.get("body") instanceof String body
                                && RepositoryActions.wrote(body, call.key())
                        ? String.valueOf(comment.get("fullDatabaseId"))
                        : null);
        return reply == null ? new Found.Absent() : new Found.Present(reply);
    }

    Performed edit(PullRequest work, Call call) {
        String id = call.input("reply");
        var access = access(work);
        var current = comment(access, work, id);
        if (current == null || current.body() == null)
            return new Performed.Refused("The reply is no longer on GitHub.");
        access.send(
                TIMEOUT,
                operation -> egress.requireDeliveryAllowed(operation),
                "github.action-edit",
                HttpMethod.PATCH,
                Map.of(
                        "body",
                        RepositoryActions.edited(call.input("text"), current.body(), call.key(), call.record("text"))),
                Void.class,
                COMMENT,
                work.owner(),
                work.name(),
                id);
        return new Performed.Done(id);
    }

    Found findEdit(PullRequest work, Call call) {
        String id = call.input("reply");
        var current = comment(readBack(work), work, id);
        return current != null && current.body() != null && RepositoryActions.wrote(current.body(), call.key())
                ? new Found.Present(id)
                : new Found.Absent();
    }

    Performed remove(PullRequest work, Call call) {
        String id = call.input("reply");
        var access = access(work);
        // Somebody can have removed it before, and that is what the action wants.
        if (comment(access, work, id) == null) return new Performed.Done(id);
        access.send(
                TIMEOUT,
                operation -> egress.requireDeliveryAllowed(operation),
                "github.action-remove",
                HttpMethod.DELETE,
                null,
                Void.class,
                COMMENT,
                work.owner(),
                work.name(),
                id);
        return new Performed.Done(id);
    }

    Found findRemoval(PullRequest work, Call call) {
        String id = call.input("reply");
        return comment(readBack(work), work, id) == null ? new Found.Present(id) : new Found.Absent();
    }

    /**
     * @return null when the pull request has no such comment. GitHub also answers "not found" to an app that lost its
     *     access, so the comment is gone only while the app can read the pull request. Otherwise this read fails
     */
    private static @Nullable Comment comment(GitHubCalls.Access access, PullRequest work, String id) {
        if (!COMMENT_ID.matcher(id).matches()) return null;
        try {
            return access.read(TIMEOUT, Comment.class, COMMENT, work.owner(), work.name(), id)
                    .getBody();
        } catch (WebClientResponseException refusal) {
            if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                    instanceof ProviderReply.NotFound)) throw refusal;
            access.read(
                    TIMEOUT,
                    Comment.class,
                    "/repos/{owner}/{repo}/pulls/{number}",
                    work.owner(),
                    work.name(),
                    work.number());
            return null;
        }
    }

    // --- Reactions ---

    /** GitHub removes a reaction by its comment and its content, so both together are its native id. */
    private static String reaction(String comment, String content) {
        return comment + ":" + content;
    }

    Performed react(PullRequest work, Call call) {
        return changeReaction(work, call.input("to"), call.input("content"), true);
    }

    Found findReaction(PullRequest work, Call call) {
        return reacted(work, call.input("to"), call.input("content"), true);
    }

    Performed unreact(PullRequest work, Call call) {
        String[] own = call.input("reaction").split(":", 2);
        return own.length == 2
                ? changeReaction(work, own[0], own[1], false)
                : new Performed.Refused("The id of the reaction is not valid.");
    }

    Found findNoReaction(PullRequest work, Call call) {
        String[] own = call.input("reaction").split(":", 2);
        return own.length == 2 ? reacted(work, own[0], own[1], false) : new Found.Unknown();
    }

    private Performed changeReaction(PullRequest work, String comment, String content, boolean wanted) {
        if (!REACTIONS.contains(content)) return new Performed.Refused("GitHub has no such reaction.");
        var subject = comment(access(work), work, comment);
        String nativeId = reaction(comment, content);
        if (subject == null || subject.nodeId() == null)
            return wanted
                    ? new Performed.Refused("The pull request has no such comment.")
                    : new Performed.Done(nativeId);
        String mutation = wanted ? "addReaction" : "removeReaction";
        return mutate(
                work,
                "mutation ActionReaction($id:ID!,$content:ReactionContent!){" + mutation
                        + "(input:{subjectId:$id,content:$content}){subject{id}}}",
                Map.of("id", subject.nodeId(), "content", content.toUpperCase(Locale.ROOT)),
                mutation,
                "subject.id",
                nativeId);
    }

    private Found reacted(PullRequest work, String comment, String content, boolean wanted) {
        var access = readBack(work);
        var subject = comment(access, work, comment);
        String nativeId = reaction(comment, content);
        if (subject == null || subject.nodeId() == null)
            return wanted ? new Found.Absent() : new Found.Present(nativeId);
        var response = access.graphQl(TIMEOUT)
                .document(REACTED)
                .variable("id", subject.nodeId())
                .execute()
                .block();
        if (response == null
                || !response.getErrors().isEmpty()
                || !(response.field("node.reactionGroups").getValue() instanceof List<?> groups))
            return new Found.Unknown();
        boolean has = groups.stream()
                .anyMatch(group -> group instanceof Map<?, ?> fields
                        && content.toUpperCase(Locale.ROOT).equals(fields.get("content"))
                        && Boolean.TRUE.equals(fields.get("viewerHasReacted")));
        return has == wanted ? new Found.Present(nativeId) : new Found.Absent();
    }

    // --- Threads ---

    Performed resolve(PullRequest work, Call call) {
        return setResolved(work, call.input("thread"), true);
    }

    Performed reopen(PullRequest work, Call call) {
        return setResolved(work, call.input("thread"), false);
    }

    Found findResolved(PullRequest work, Call call) {
        return resolved(work, call.input("thread"), true);
    }

    Found findReopened(PullRequest work, Call call) {
        return resolved(work, call.input("thread"), false);
    }

    private Performed setResolved(PullRequest work, String firstComment, boolean wanted) {
        var thread = thread(access(work), work, firstComment);
        if (thread == null) return new Performed.Refused("The pull request has no such thread.");
        if (!thread.own()) return new Performed.Refused("Another account started the thread.");
        if (thread.resolved() == wanted) return new Performed.Done(thread.id());
        // Who resolved the thread decided that it is done.
        if (!wanted && !thread.resolvedByApp()) return new Performed.Refused("Another account resolved the thread.");
        String mutation = wanted ? "resolveReviewThread" : "unresolveReviewThread";
        return mutate(
                work,
                "mutation ActionThread($id:ID!){" + mutation + "(input:{threadId:$id}){thread{id}}}",
                Map.of("id", thread.id()),
                mutation,
                "thread.id",
                thread.id());
    }

    private Found resolved(PullRequest work, String firstComment, boolean wanted) {
        var thread = thread(readBack(work), work, firstComment);
        return thread != null && thread.resolved() == wanted ? new Found.Present(thread.id()) : new Found.Absent();
    }

    /** The thread that starts with the comment; null when a complete read of the pull request finds none. */
    private static @Nullable ReviewThread thread(GitHubCalls.Access access, PullRequest work, String firstComment) {
        Map<String, Object> pullRequest = Map.of("owner", work.owner(), "name", work.name(), "number", work.number());
        return firstOf(access, THREADS, pullRequest, "repository.pullRequest.reviewThreads", (thread, response) -> {
            if (!(thread.get("id") instanceof String id)
                    || !(thread.get("isResolved") instanceof Boolean resolved)
                    || !(thread.get("comments") instanceof Map<?, ?> comments)
                    || !(comments.get("nodes") instanceof List<?> nodes)
                    || nodes.isEmpty()
                    || !(nodes.getFirst() instanceof Map<?, ?> first)
                    || !firstComment.equals(String.valueOf(first.get("fullDatabaseId")))) return null;
            Object app = response.field("viewer.databaseId").getValue();
            Object resolver = thread.get("resolvedBy") instanceof Map<?, ?> account ? account.get("databaseId") : null;
            return new ReviewThread(
                    id,
                    resolved,
                    Boolean.TRUE.equals(first.get("viewerDidAuthor")),
                    app != null && resolver != null && String.valueOf(app).equals(String.valueOf(resolver)));
        });
    }

    @FunctionalInterface
    private interface Match<T> {
        @Nullable
        T of(Map<?, ?> node, ClientGraphQlResponse response);
    }

    /**
     * The first match in all pages of a list.
     *
     * @return null when the complete list has no match
     * @throws IllegalStateException when the list could not be read to its end
     */
    private static <T> @Nullable T firstOf(
            GitHubCalls.Access access, String document, Map<String, Object> variables, String list, Match<T> match) {
        var client = access.graphQl(TIMEOUT);
        var given = new HashMap<String, @Nullable Object>(variables);
        for (int page = 0; page < MOST_PAGES; page++) {
            var response = client.document(document).variables(given).execute().block();
            if (response == null
                    || !response.getErrors().isEmpty()
                    || !(response.field(list).getValue() instanceof Map<?, ?> found)
                    || !(found.get("nodes") instanceof List<?> nodes)
                    || !(found.get("pageInfo") instanceof Map<?, ?> pageInfo))
                throw new IllegalStateException("GitHub did not answer " + list);
            for (Object node : nodes) {
                T matched = node instanceof Map<?, ?> fields ? match.of(fields, response) : null;
                if (matched != null) return matched;
            }
            if (!Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) return null;
            if (!(pageInfo.get("endCursor") instanceof String after)) break;
            given.put("after", after);
        }
        throw new IllegalStateException("GitHub did not list " + list + " to its end");
    }

    /**
     * One mutation. GitHub answers a refusal with an error and no value for the mutation, and then it changed nothing.
     *
     * @param mutation the field of the mutation
     * @param confirmation the field below it that only a mutation that ran returns
     */
    private Performed mutate(
            PullRequest work,
            String document,
            Map<String, @Nullable Object> variables,
            String mutation,
            String confirmation,
            String nativeId) {
        var write = new GraphQlWrite(egress);
        var response = write.send(
                access(work).graphQl(TIMEOUT, write).document(document).variables(variables));
        if (response == null) return new Performed.Unknown();
        if (response.field(mutation + "." + confirmation).getValue() != null) return new Performed.Done(nativeId);
        return !response.getErrors().isEmpty() && response.field(mutation).getValue() == null
                ? new Performed.Refused("GitHub refused the action.")
                : new Performed.Unknown();
    }
}
