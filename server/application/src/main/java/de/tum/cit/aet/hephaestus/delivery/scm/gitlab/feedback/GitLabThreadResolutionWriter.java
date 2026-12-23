package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.GitLabMrResolver.MrCoordinates;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadChange;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Resolves and reopens the GitLab discussion that an owned line note starts. */
@Component
@ConditionalOnServerRole
@OutboundEgressGateway
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabThreadResolutionWriter implements ThreadResolutionWriter {

    private final GitLabNotesApi http;
    private final GitLabGraphQlClientProvider gitLabProvider;
    private final GitLabCalls gitlab;
    private final OutboundEgressGuard egressGuard;
    private final ScmFeedbackTargetResolver targets;

    GitLabThreadResolutionWriter(
            GitLabNotesApi http,
            GitLabGraphQlClientProvider gitLabProvider,
            GitLabCalls gitlab,
            OutboundEgressGuard egressGuard,
            ScmFeedbackTargetResolver targets) {
        this.http = http;
        this.gitLabProvider = gitLabProvider;
        this.gitlab = gitlab;
        this.egressGuard = egressGuard;
        this.targets = targets;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public @Nullable String actor(FeedbackTarget target) {
        long workspaceId = target.item().workspaceId();
        try {
            return actor(workspaceId, gitlab.ofWorkspace(workspaceId));
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private String actor(long workspaceId, GitLabCalls.Access access) {
        return Long.toString(http.currentUser(workspaceId, GitLabNotesApi.account(access)));
    }

    // GitLab reports a reopened discussion without the account that reopened it, so Hephaestus's own reopen would
    // read as a person's. A problem that comes back reaches the developer through a new note instead.
    @Override
    public boolean reopensThreads() {
        return false;
    }

    // A discussion is resolved when its resolvable notes are; the owned note starts it, so its flag is the thread's.
    @Override
    public ThreadChange resolveThread(FeedbackTarget target, CopyReceipt copy, boolean resolved, String actor) {
        String subject = targets.subject(target, kind());
        long workspaceId = target.item().workspaceId();
        var locator = locator(copy);
        if (locator == null)
            return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.NOT_OWNED, "Copy has no GitLab thread identity");
        if (gitLabProvider.isRateLimitCritical(workspaceId))
            return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "The GitLab rate limit is critical");
        var limited =
                ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "The GitLab rate limit holds the change");
        try {
            MrCoordinates mr = GitLabMrResolver.parseSubjectExternalId(subject);
            var access = gitlab.ofWorkspace(workspaceId);
            // The account that wrote the note is the account that resolves it: the actor recorded before this write.
            long author = Long.parseLong(actor);
            GitLabNotesApi.Answer read = readDiscussion(workspaceId, access, mr, locator);
            if (GitLabNotesApi.notFound(read)) {
                return http.readable(workspaceId, GitLabNotesApi.mergeRequest(access, mr, ""), mr.iid())
                        ? ThreadChange.of(
                                copy.copyId(), ThreadChange.Outcome.GONE, "The provider thread no longer exists")
                        : ThreadChange.of(
                                copy.copyId(), ThreadChange.Outcome.TRANSIENT, "The merge request could not be read");
            }
            // A failed read says nothing about the thread: it is read again, never taken for a thread that is not ours.
            JsonNode found = read.status() == 200 ? read.json() : null;
            if (found == null)
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.TRANSIENT, "The discussion could not be read");
            if (GitLabDiscussionNotes.writtenByAnother(
                    found.path("notes").path(0), locator.noteId(), locator.type(), author))
                return ThreadChange.of(
                        copy.copyId(),
                        ThreadChange.Outcome.WRITTEN_BY_ANOTHER_ACCOUNT,
                        "Another account than the current one wrote the note");
            Boolean current = threadState(found, locator.noteId(), locator.type(), author);
            if (current == null)
                return ThreadChange.of(
                        copy.copyId(),
                        ThreadChange.Outcome.NOT_OWNED,
                        "The thread no longer starts with the owned note");
            if (resolvedByOther(found, author))
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.TAKEN, "Another account resolved the thread");
            if (current == resolved) return ThreadChange.done(copy.copyId());
            if (resolved && repliedByOther(found, author))
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.REPLIED, "A person replied after the owned note");
            if (!egressGuard.deliveryAllowed(
                    resolved ? "gitlab.resolve-feedback-thread" : "gitlab.reopen-feedback-thread"))
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "Silent Mode holds the change");
            GitLabNotesApi.Answer written;
            try {
                written = http.exchange(
                        workspaceId,
                        HttpMethod.PUT,
                        GitLabNotesApi.discussion(access, mr, locator.segment()),
                        Map.of("resolved", resolved));
            } catch (OutboundEgressSuppressedException silenced) {
                throw silenced;
            } catch (RuntimeException unknown) {
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Provider thread change outcome is unknown");
            }
            // GitLab counts before it writes, so a limited change was not made.
            if (written.status() == 429) return limited;
            JsonNode answer = written.status() == 200 ? written.json() : null;
            Boolean stored = answer == null ? null : threadState(answer, locator.noteId(), locator.type(), author);
            return Objects.equals(stored, resolved)
                    ? ThreadChange.done(copy.copyId())
                    : ThreadChange.of(
                            copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Provider did not confirm the thread state");
        } catch (OutboundEgressSuppressedException silenced) {
            // Silent Mode engaged between the check and the write: nothing was written.
            return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "Silent Mode holds the change");
        } catch (RuntimeException e) {
            return ProviderReply.causeOf(e, ProviderReply.ThrottleException.class) == null
                    ? ThreadChange.of(copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Provider thread change failed")
                    : limited;
        }
    }

    @Override
    public @Nullable Boolean readResolved(FeedbackTarget target, CopyReceipt copy) {
        String subject = targets.subject(target, kind());
        long workspaceId = target.item().workspaceId();
        var locator = locator(copy);
        if (locator == null || gitLabProvider.isRateLimitCritical(workspaceId)) return null;
        GitLabNotesApi.Answer read;
        String actor;
        try {
            var access = gitlab.ofWorkspace(workspaceId);
            actor = actor(workspaceId, access);
            read = readDiscussion(workspaceId, access, GitLabMrResolver.parseSubjectExternalId(subject), locator);
        } catch (RuntimeException unavailable) {
            return null;
        }
        var found = read.status() == 200 ? read.json() : null;
        return found == null ? null : threadState(found, locator.noteId(), locator.type(), Long.parseLong(actor));
    }

    private GitLabNotesApi.Answer readDiscussion(
            long workspaceId, GitLabCalls.Access access, MrCoordinates mr, DiscussionLocator locator) {
        return http.exchange(
                workspaceId, HttpMethod.GET, GitLabNotesApi.discussion(access, mr, locator.segment()), null);
    }

    private record DiscussionLocator(String segment, String type, long noteId) {}

    private static @Nullable DiscussionLocator locator(CopyReceipt copy) {
        String externalRef = copy.externalRef();
        String thread = copy.threadRef();
        var ref = externalRef == null ? null : GitLabDiscussionNotes.NOTE_REF.matcher(externalRef);
        String segment = thread != null && thread.startsWith(GitLabDiscussionNotes.DISCUSSION_GID)
                ? thread.substring(GitLabDiscussionNotes.DISCUSSION_GID.length())
                : "";
        return ref == null
                        || !ref.matches()
                        || !GitLabDiscussionNotes.SEGMENT.matcher(segment).matches()
                ? null
                : new DiscussionLocator(segment, ref.group(1), Long.parseLong(ref.group(2)));
    }

    /**
     * Whether the discussion that starts with the owned note is resolved: every resolvable note is. GitLab resolves
     * notes one by one, so a resolved first note does not resolve the discussion. Null when the discussion does not
     * start with the owned note.
     */
    private static @Nullable Boolean threadState(JsonNode discussion, long noteId, String type, long author) {
        if (!discussion.path("notes").isArray() || discussion.path("notes").isEmpty()) return null;
        JsonNode first = discussion.path("notes").get(0);
        if (!GitLabDiscussionNotes.ownNote(first, noteId, type, author)
                || !first.path("resolvable").booleanValue()) return null;
        boolean resolved = true;
        for (JsonNode note : discussion.path("notes")) {
            if (!note.path("resolvable").booleanValue()) continue;
            if (!note.path("resolved").isBoolean()) return null;
            resolved &= note.path("resolved").booleanValue();
        }
        return resolved;
    }

    /** Whether another account resolved any note of the discussion: a person's state, which Hephaestus keeps. */
    private static boolean resolvedByOther(JsonNode discussion, long author) {
        for (JsonNode note : discussion.path("notes")) {
            if (!note.path("resolvable").booleanValue()
                    || !note.path("resolved").booleanValue()) continue;
            JsonNode resolver = note.path("resolved_by");
            if (!resolver.path("id").isIntegralNumber() || resolver.path("id").longValue() != author) return true;
        }
        return false;
    }

    // A person's reply anywhere after the owned note keeps the discussion open, also when a later note is the
    // account's own. A system note, such as "resolved all threads", is no reply.
    private static boolean repliedByOther(JsonNode discussion, long author) {
        var notes = discussion.path("notes");
        for (int index = 1; index < notes.size(); index++) {
            JsonNode note = notes.get(index);
            if (note.path("system").booleanValue()) continue;
            if (!note.path("author").path("id").isIntegralNumber()
                    || note.path("author").path("id").longValue() != author) return true;
        }
        return false;
    }
}
