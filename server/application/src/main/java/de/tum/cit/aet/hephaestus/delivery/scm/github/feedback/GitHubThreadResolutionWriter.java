package de.tum.cit.aet.hephaestus.delivery.scm.github.feedback;

import static de.tum.cit.aet.hephaestus.delivery.scm.github.feedback.GitHubPrNodeIdResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadChange;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

/** Resolves and reopens the GitHub review thread that an owned line note starts. */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
public class GitHubThreadResolutionWriter implements ThreadResolutionWriter {

    private final GitHubGraphQlClientProvider gitHubProvider;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackTargetResolver targets;

    GitHubThreadResolutionWriter(
            GitHubGraphQlClientProvider gitHubProvider,
            OutboundEgressGuard egressGuard,
            ScmFeedbackTargetResolver targets) {
        this.gitHubProvider = gitHubProvider;
        this.egressGuard = egressGuard;
        this.targets = targets;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    // An installation token's viewer is the app's bot, whose id a webhook names as the sender of the bot's own changes.
    @Override
    public @Nullable String actor(FeedbackTarget target) {
        try {
            var response = gitHubProvider
                    .forScope(target.item().workspaceId(), GRAPHQL_TIMEOUT)
                    .document("query FeedbackThreadActor{viewer{databaseId}}")
                    .execute()
                    .block();
            if (response == null || !response.getErrors().isEmpty()) return null;
            Object id = response.field("viewer.databaseId").getValue();
            return id instanceof Number number && number.longValue() > 0 ? Long.toString(number.longValue()) : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    @Override
    public ThreadChange resolveThread(FeedbackTarget target, CopyReceipt copy, boolean resolved, String actor) {
        targets.subject(target, kind());
        long workspaceId = target.item().workspaceId();
        String thread = copy.threadRef();
        String note = copy.externalRef();
        if (thread == null || thread.isBlank() || note == null || note.isBlank())
            return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.NOT_OWNED, "Copy has no provider thread");
        try {
            var read = readThread(workspaceId, thread);
            if (read == null || !read.getErrors().isEmpty())
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.TRANSIENT, "The thread could not be read");
            Object node = read.field("node").getValue();
            if (node == null)
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.GONE, "The provider thread no longer exists");
            if (!(node instanceof Map<?, ?> found)
                    || !thread.equals(found.get("id"))
                    || !(found.get("isResolved") instanceof Boolean current)) return notOwned(copy);
            Boolean own = startsWithOwn(found, note);
            if (own == null) return notOwned(copy);
            if (!own)
                return ThreadChange.of(
                        copy.copyId(),
                        ThreadChange.Outcome.WRITTEN_BY_ANOTHER_ACCOUNT,
                        "Another account than the current one wrote the note");
            // A bot is no GitHub User, so a resolve by the app's bot names no resolver; a person always has one.
            boolean resolvedByOther = current
                    && found.get("resolvedBy") instanceof Map<?, ?> resolver
                    && !actor.equals(String.valueOf(resolver.get("databaseId")));
            if (resolvedByOther)
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.TAKEN, "Another account resolved the thread");
            if (current == resolved) return ThreadChange.done(copy.copyId());
            if (resolved && repliedByOther(found))
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.REPLIED, "A person replied after the owned note");
            if (!egressGuard.deliveryAllowed(
                    resolved ? "github.resolve-feedback-thread" : "github.reopen-feedback-thread"))
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "Silent Mode holds the change");
            String field = resolved ? "resolveReviewThread" : "unresolveReviewThread";
            var write = new GraphQlWrite(egressGuard);
            var request = gitHubProvider
                    .forWrites(workspaceId, GRAPHQL_TIMEOUT, write)
                    .document(
                            resolved
                                    ? "mutation ResolveFeedbackThread($id:ID!){resolveReviewThread(input:{threadId:$id}){thread{id isResolved}}}"
                                    : "mutation ReopenFeedbackThread($id:ID!){unresolveReviewThread(input:{threadId:$id}){thread{id isResolved}}}")
                    .variable("id", thread);
            var written = write.send(request);
            if (written == null || !written.getErrors().isEmpty())
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Provider did not confirm the thread state");
            String id = written.field(field + ".thread.id").getValue();
            Boolean state = written.field(field + ".thread.isResolved").getValue();
            return thread.equals(id) && Objects.equals(state, resolved)
                    ? ThreadChange.done(copy.copyId())
                    : ThreadChange.of(
                            copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Provider did not confirm the thread state");
        } catch (OutboundEgressSuppressedException silenced) {
            // Silent Mode engaged between the check and the write: nothing was written.
            return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "Silent Mode holds the change");
        } catch (RuntimeException e) {
            if (ProviderReply.causeOf(e, ProviderReply.ThrottleException.class) != null)
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "GitHub limits its calls now");
            return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Provider thread change failed");
        }
    }

    @Override
    public @Nullable Boolean readResolved(FeedbackTarget target, CopyReceipt copy) {
        targets.subject(target, kind());
        long workspaceId = target.item().workspaceId();
        String thread = copy.threadRef();
        String note = copy.externalRef();
        if (thread == null || thread.isBlank() || note == null || note.isBlank()) return null;
        ClientGraphQlResponse response;
        try {
            response = readThread(workspaceId, thread);
        } catch (RuntimeException failure) {
            if (ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class) == null) throw failure;
            return null;
        }
        if (response == null || !response.getErrors().isEmpty()) return null;
        if (!(response.field("node").getValue() instanceof Map<?, ?> found)
                || !thread.equals(found.get("id"))
                || !Boolean.TRUE.equals(startsWithOwn(found, note))) return null;
        return found.get("isResolved") instanceof Boolean resolved ? resolved : null;
    }

    private @Nullable ClientGraphQlResponse readThread(long workspaceId, String thread) {
        return gitHubProvider
                .forScope(workspaceId, GRAPHQL_TIMEOUT)
                .document("query ReadFeedbackThread($id:ID!){node(id:$id){__typename ... on"
                        + " PullRequestReviewThread{id isResolved resolvedBy{databaseId}"
                        + " comments(first:100){totalCount nodes{id viewerDidAuthor}}}}}")
                .variable("id", thread)
                .execute()
                .block();
    }

    /**
     * Whether a comment after the owned note is not the token account's: a person replied, also when a later comment is
     * the account's own. A thread longer than one read counts as replied, because the read cannot prove otherwise.
     */
    private static boolean repliedByOther(Map<?, ?> thread) {
        if (!(thread.get("comments") instanceof Map<?, ?> comments)
                || !(comments.get("nodes") instanceof List<?> nodes)
                || !(comments.get("totalCount") instanceof Number total)
                || total.intValue() != nodes.size()) return true;
        for (int index = 1; index < nodes.size(); index++)
            if (!(nodes.get(index) instanceof Map<?, ?> comment)
                    || !Boolean.TRUE.equals(comment.get("viewerDidAuthor"))) return true;
        return false;
    }

    private static ThreadChange notOwned(CopyReceipt copy) {
        return ThreadChange.of(
                copy.copyId(), ThreadChange.Outcome.NOT_OWNED, "The thread no longer starts with the owned note");
    }

    /**
     * Whether the token's account wrote the recorded note that starts the thread. Null when the thread starts with
     * another note, or when GitHub does not say who wrote it.
     */
    private static @Nullable Boolean startsWithOwn(Map<?, ?> thread, String note) {
        if (thread.get("comments") instanceof Map<?, ?> comments
                && comments.get("nodes") instanceof List<?> nodes
                && !nodes.isEmpty()
                && nodes.getFirst() instanceof Map<?, ?> first
                && note.equals(first.get("id"))
                && first.get("viewerDidAuthor") instanceof Boolean own) return own;
        return null;
    }
}
