package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.RepositoryActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The calls of the actions that a session proposes on a thread of a merge request. A thread is named by the id of its
 * discussion and a note by its own id, as the REST API of GitLab names them.
 */
@Component
@OutboundEgressGateway
@RequiredArgsConstructor
class GitLabThreadCalls {
    /** GitLab takes the name of any emoji. These mean the same as the reactions of GitHub. */
    static final List<String> REACTIONS =
            List.of("thumbsup", "thumbsdown", "laughing", "tada", "confused", "heart", "rocket", "eyes");

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final int PAGE = 100;
    /** A note with more reactions is not read to its end. */
    private static final int MOST_PAGES = 20;

    private static final Pattern DISCUSSION_ID = Pattern.compile("[0-9a-f]{40}");
    private static final Pattern NOTE_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern REACTION = Pattern.compile("([1-9][0-9]{0,18}):([1-9][0-9]{0,18})");

    private static final String MERGE_REQUEST = "/projects/{project}/merge_requests/{iid}";
    private static final String DISCUSSION = MERGE_REQUEST + "/discussions/{discussion}";
    private static final String NOTE = MERGE_REQUEST + "/notes/{note}";
    private static final String AWARDS = NOTE + "/award_emoji";

    private final GitLabCalls gitLab;
    private final RepositoryActions actions;
    private final OutboundEgressGuard egress;

    /** One merge request, at the present path of its project. */
    record MergeRequest(long workspaceId, long connectionId, String repository, int iid) {
        static MergeRequest at(ActionPerformer.Target target, String repository, int number) {
            return new MergeRequest(target.workspaceId(), target.connectionId(), repository, number);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record User(@Nullable Long id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Note(
            @Nullable Long id,
            @Nullable String body,
            @Nullable User author,
            @Nullable Boolean resolvable,
            @Nullable Boolean resolved,
            @JsonProperty("resolved_by") @Nullable User resolvedBy) {
        boolean isOf(long account) {
            return author != null && author.id() != null && author.id() == account;
        }

        boolean isResolvedBy(long account) {
            return resolvedBy != null && resolvedBy.id() != null && resolvedBy.id() == account;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Discussion(@Nullable String id, @Nullable List<Note> notes) {
        List<Note> all() {
            return notes == null ? List.of() : notes;
        }

        List<Note> resolvable() {
            return all().stream()
                    .filter(note -> Boolean.TRUE.equals(note.resolvable()))
                    .toList();
        }

        /** A thread is resolved when each of its notes that can be resolved is. */
        boolean resolved() {
            var notes = resolvable();
            return !notes.isEmpty() && notes.stream().allMatch(note -> Boolean.TRUE.equals(note.resolved()));
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Award(
            @Nullable Long id,
            @Nullable String name,
            @Nullable User user) {}

    ActionPerformer performer(RepositoryActions.Write<MergeRequest> write, RepositoryActions.Read<MergeRequest> read) {
        return actions.performer(IntegrationKind.GITLAB, MergeRequest::at, write, read);
    }

    private GitLabCalls.Access access(MergeRequest work) {
        return gitLab.ofWorkspace(work.workspaceId(), work.connectionId());
    }

    /** A workspace that is suspended meanwhile still learns what became of a write that started. */
    private GitLabCalls.Access readBack(MergeRequest work) {
        return gitLab.ofWorkspace(work.workspaceId(), work.connectionId(), ConnectionPurpose.STARTED_WRITE);
    }

    private <T> @Nullable T send(
            GitLabCalls.Access access,
            MergeRequest work,
            String operation,
            HttpMethod method,
            @Nullable Object payload,
            Class<T> body,
            String uri,
            Object... below) {
        return access.send(
                        TIMEOUT,
                        write -> egress.requireDeliveryAllowed(write),
                        operation,
                        method,
                        payload,
                        body,
                        uri,
                        variables(work, below))
                .getBody();
    }

    private static Object[] variables(MergeRequest work, Object... below) {
        var all = new ArrayList<Object>(List.of(work.repository(), work.iid()));
        all.addAll(List.of(below));
        return all.toArray();
    }

    /**
     * @return null when the merge request has no such part. GitLab also answers "not found" to an account that lost its
     *     access, so the part is gone only while the account can read the merge request. Otherwise this read fails
     */
    private static <T> @Nullable T part(
            GitLabCalls.Access access, MergeRequest work, Class<T> body, String uri, Object... below) {
        try {
            return access.read(TIMEOUT, body, uri, variables(work, below)).getBody();
        } catch (WebClientResponseException refusal) {
            if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                    instanceof ProviderReply.NotFound)) throw refusal;
            access.read(TIMEOUT, User.class, MERGE_REQUEST, variables(work));
            return null;
        }
    }

    /** The account of the token. Only what it wrote is Hephaestus's own. */
    private static long account(GitLabCalls.Access access) {
        var user = access.read(TIMEOUT, User.class, "/user").getBody();
        if (user == null || user.id() == null) throw new IllegalStateException("GitLab did not name the account");
        return user.id();
    }

    // --- Notes ---

    Performed reply(MergeRequest work, Call call) {
        String discussion = call.input("to");
        if (!DISCUSSION_ID.matcher(discussion).matches())
            return new Performed.Refused("The id of the thread is not valid.");
        var written = send(
                access(work),
                work,
                "gitlab.action-reply",
                HttpMethod.POST,
                Map.of("body", RepositoryActions.body(call.input("text"), List.of(call.key()), call.record("text"))),
                Note.class,
                DISCUSSION + "/notes",
                discussion);
        return written == null || written.id() == null
                ? new Performed.Unknown()
                : new Performed.Done(written.id().toString());
    }

    /** A person can delete the reply, so a read that does not find it proves nothing about the write. */
    Found findReply(MergeRequest work, Call call) {
        var access = readBack(work);
        var discussion = part(access, work, Discussion.class, DISCUSSION, call.input("to"));
        if (discussion == null) return new Found.Absent();
        long account = account(access);
        for (Note note : discussion.all()) {
            if (note.id() != null
                    && note.isOf(account)
                    && note.body() != null
                    && RepositoryActions.wrote(note.body(), call.key()))
                return new Found.Present(note.id().toString());
        }
        return new Found.Absent();
    }

    Performed edit(MergeRequest work, Call call) {
        String id = call.input("reply");
        var access = access(work);
        var current = note(access, work, id);
        if (current == null || current.body() == null)
            return new Performed.Refused("The reply is no longer on GitLab.");
        send(
                access,
                work,
                "gitlab.action-edit",
                HttpMethod.PUT,
                Map.of(
                        "body",
                        RepositoryActions.edited(call.input("text"), current.body(), call.key(), call.record("text"))),
                Void.class,
                NOTE,
                id);
        return new Performed.Done(id);
    }

    Found findEdit(MergeRequest work, Call call) {
        String id = call.input("reply");
        var current = note(readBack(work), work, id);
        return current != null && current.body() != null && RepositoryActions.wrote(current.body(), call.key())
                ? new Found.Present(id)
                : new Found.Absent();
    }

    Performed remove(MergeRequest work, Call call) {
        String id = call.input("reply");
        var access = access(work);
        // Somebody can have removed it before, and that is what the action wants.
        if (note(access, work, id) == null) return new Performed.Done(id);
        send(access, work, "gitlab.action-remove", HttpMethod.DELETE, null, Void.class, NOTE, id);
        return new Performed.Done(id);
    }

    Found findRemoval(MergeRequest work, Call call) {
        String id = call.input("reply");
        return note(readBack(work), work, id) == null ? new Found.Present(id) : new Found.Absent();
    }

    private static @Nullable Note note(GitLabCalls.Access access, MergeRequest work, String id) {
        return NOTE_ID.matcher(id).matches() ? part(access, work, Note.class, NOTE, id) : null;
    }

    // --- Reactions ---

    Performed react(MergeRequest work, Call call) {
        String note = call.input("to");
        String name = call.input("content");
        if (!REACTIONS.contains(name)) return new Performed.Refused("Hephaestus does not use this reaction.");
        var access = access(work);
        if (note(access, work, note) == null) return new Performed.Refused("The merge request has no such note.");
        // GitLab refuses a second reaction of the same name, so an earlier one is the answer.
        String own = ownReaction(access, work, note, name);
        if (own != null) return new Performed.Done(own);
        var added = send(
                access, work, "gitlab.action-react", HttpMethod.POST, Map.of("name", name), Award.class, AWARDS, note);
        return added == null || added.id() == null
                ? new Performed.Unknown()
                : new Performed.Done(note + ":" + added.id());
    }

    Found findReaction(MergeRequest work, Call call) {
        var access = readBack(work);
        String note = call.input("to");
        if (note(access, work, note) == null) return new Found.Absent();
        String own = ownReaction(access, work, note, call.input("content"));
        return own == null ? new Found.Absent() : new Found.Present(own);
    }

    Performed unreact(MergeRequest work, Call call) {
        String id = call.input("reaction");
        var own = REACTION.matcher(id);
        if (!own.matches()) return new Performed.Refused("The id of the reaction is not valid.");
        var access = access(work);
        String award = AWARDS + "/{award}";
        if (part(access, work, Award.class, award, own.group(1), own.group(2)) == null) return new Performed.Done(id);
        send(
                access,
                work,
                "gitlab.action-unreact",
                HttpMethod.DELETE,
                null,
                Void.class,
                award,
                own.group(1),
                own.group(2));
        return new Performed.Done(id);
    }

    Found findNoReaction(MergeRequest work, Call call) {
        String id = call.input("reaction");
        var own = REACTION.matcher(id);
        if (!own.matches()) return new Found.Unknown();
        return part(readBack(work), work, Award.class, AWARDS + "/{award}", own.group(1), own.group(2)) == null
                ? new Found.Present(id)
                : new Found.Absent();
    }

    /** The native id of the account's reaction on the note: the note and the reaction, because GitLab needs both. */
    private static @Nullable String ownReaction(
            GitLabCalls.Access access, MergeRequest work, String note, String name) {
        long account = account(access);
        for (int page = 1; page <= MOST_PAGES; page++) {
            Award[] awards = access.read(
                            TIMEOUT,
                            Award[].class,
                            AWARDS + "?per_page={size}&page={page}",
                            variables(work, note, PAGE, page))
                    .getBody();
            if (awards == null) throw new IllegalStateException("GitLab did not list the reactions");
            for (Award award : awards) {
                if (award.id() != null
                        && name.equals(award.name())
                        && award.user() != null
                        && award.user().id() != null
                        && award.user().id() == account) return note + ":" + award.id();
            }
            if (awards.length < PAGE) return null;
        }
        throw new IllegalStateException("The note has more reactions than one lookup reads");
    }

    // --- Threads ---

    Performed resolve(MergeRequest work, Call call) {
        return setResolved(work, call.input("thread"), true);
    }

    Performed reopen(MergeRequest work, Call call) {
        return setResolved(work, call.input("thread"), false);
    }

    Found findResolved(MergeRequest work, Call call) {
        return resolved(work, call.input("thread"), true);
    }

    Found findReopened(MergeRequest work, Call call) {
        return resolved(work, call.input("thread"), false);
    }

    private Performed setResolved(MergeRequest work, String id, boolean wanted) {
        var access = access(work);
        var thread = discussion(access, work, id);
        if (thread == null || thread.resolvable().isEmpty())
            return new Performed.Refused("The merge request has no such thread that can be resolved.");
        long account = account(access);
        if (!thread.all().getFirst().isOf(account)) return new Performed.Refused("Another account started the thread.");
        if (thread.resolved() == wanted) return new Performed.Done(id);
        // Who resolved the thread decided that it is done.
        if (!wanted && !thread.resolvable().stream().allMatch(note -> note.isResolvedBy(account)))
            return new Performed.Refused("Another account resolved the thread.");
        send(
                access,
                work,
                wanted ? "gitlab.action-resolve" : "gitlab.action-reopen",
                HttpMethod.PUT,
                Map.of("resolved", wanted),
                Void.class,
                DISCUSSION,
                id);
        return new Performed.Done(id);
    }

    private Found resolved(MergeRequest work, String id, boolean wanted) {
        var thread = discussion(readBack(work), work, id);
        return thread != null && !thread.resolvable().isEmpty() && thread.resolved() == wanted
                ? new Found.Present(id)
                : new Found.Absent();
    }

    private static @Nullable Discussion discussion(GitLabCalls.Access access, MergeRequest work, String id) {
        return DISCUSSION_ID.matcher(id).matches() ? part(access, work, Discussion.class, DISCUSSION, id) : null;
    }
}
