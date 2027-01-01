package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback.GitLabMrResolver.MrCoordinates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;

/**
 * Changes or deletes recorded notes. It reads each note first, so a write reaches only a note of this account that
 * carries the key of a delivery.
 */
@RequiredArgsConstructor
final class GitLabOwnNotes {
    private static final Logger log = LoggerFactory.getLogger(GitLabOwnNotes.class);

    private final GitLabCalls gitlab;
    private final GitLabNotesApi http;
    private final OutboundEgressGuard egressGuard;

    /** Whether a text carries the key of a delivery, so Hephaestus wrote it as a copy. */
    private final Predicate<String> delivered;

    /** The new text of one of the author's own notes, or null when this note does not belong to the copy. */
    @FunctionalInterface
    interface Rewrite {
        @Nullable
        String body(CopyReceipt copy, GitLabCalls.Access access, String type, String original);
    }

    List<CopyUpdateReceipt> rewrite(
            WorkspaceConnectionRef source, String subject, List<CopyReceipt> copies, Rewrite rewrite) {
        return correct(source, subject, copies, (copy, note, original) -> {
            String rewritten = rewrite.body(copy, note.access(), note.type(), original);
            if (rewritten == null)
                return GitLabDiscussionNotes.unsupported(copy, "Existing copy authority could not be verified");
            if (original.equals(rewritten)) return GitLabDiscussionNotes.edited(copy);
            egressGuard.requireDeliveryAllowed("gitlab.correct-feedback-copy");
            GitLabNotesApi.Answer written = http.exchange(HttpMethod.PUT, note.address(), Map.of("body", rewritten));
            if (written.reply() instanceof ProviderReply.Throttled) return CopyUpdateReceipt.limited(copy.copyId());
            JsonNode stored = written.json();
            boolean confirmed = stored != null
                    && GitLabDiscussionNotes.ownNote(stored, note.id(), note.type(), note.author())
                    && rewritten.equals(GitLabDiscussionNotes.text(stored, "body"));
            return confirmed
                    ? GitLabDiscussionNotes.edited(copy)
                    : CopyUpdateReceipt.transientFailure(copy.copyId(), "Provider did not confirm the correction");
        });
    }

    List<CopyUpdateReceipt> delete(WorkspaceConnectionRef source, String subject, List<CopyReceipt> copies) {
        return correct(source, subject, copies, (copy, note, original) -> {
            egressGuard.requireDeliveryAllowed("gitlab.delete-feedback-copy");
            GitLabNotesApi.Answer deleted = http.exchange(HttpMethod.DELETE, note.address(), null);
            // Without a confirmation, the next attempt reads the note first and finds it gone.
            return switch (deleted.reply()) {
                case ProviderReply.Ok() -> CopyUpdateReceipt.gone(copy.copyId(), "The provider copy was deleted");
                case ProviderReply.Throttled ignored -> CopyUpdateReceipt.limited(copy.copyId());
                default -> CopyUpdateReceipt.transientFailure(copy.copyId(), "Provider did not confirm the deletion");
            };
        });
    }

    @Nullable
    CopyReceipt confirm(WorkspaceConnectionRef source, String subject, CopyReceipt copy, String marker) {
        var read = correct(
                source,
                subject,
                List.of(copy),
                (address, note, body) -> ScmCommentFormatter.carries(body, marker)
                        ? GitLabDiscussionNotes.edited(address)
                        : GitLabDiscussionNotes.unsupported(address, "The edit marker was not found"));
        return read.getFirst().kind() == CopyUpdateKind.EDITED ? copy : null;
    }

    /** Gives the text of an own note to {@code words}. The receipt says whether the note is gone. */
    CopyUpdateReceipt read(WorkspaceConnectionRef source, String subject, CopyReceipt copy, Consumer<String> words) {
        return correct(source, subject, List.of(copy), (address, note, body) -> {
                    words.accept(body);
                    return GitLabDiscussionNotes.edited(address);
                })
                .getFirst();
    }

    /** One note that this account wrote, with its address and the account. */
    private record OwnNote(
            GitLabNotesApi.Request address, GitLabCalls.Access access, long id, String type, long author) {}

    /** The write on one own note, after its text was read. A failure leaves its outcome unknown. */
    @FunctionalInterface
    private interface Correction {
        CopyUpdateReceipt apply(CopyReceipt copy, OwnNote note, String original);
    }

    private List<CopyUpdateReceipt> correct(
            WorkspaceConnectionRef source, String subject, List<CopyReceipt> copies, Correction correction) {
        List<CopyUpdateReceipt> outcomes = new ArrayList<>();
        GitLabCalls.Access access = null;
        Long author = null;
        for (CopyReceipt copy : copies) {
            String externalRef = copy.externalRef();
            if (externalRef == null || externalRef.isBlank()) {
                outcomes.add(
                        CopyUpdateReceipt.transientFailure(copy.copyId(), "Copy has no recorded provider reference"));
                continue;
            }
            var ref = GitLabDiscussionNotes.NOTE_REF.matcher(externalRef);
            if (!ref.matches()) {
                outcomes.add(GitLabDiscussionNotes.unsupported(copy, "Existing copy has no GitLab note identity"));
                continue;
            }
            String type = ref.group(1);
            long noteId = Long.parseLong(ref.group(2));
            GitLabNotesApi.Request note;
            GitLabNotesApi.Request user;
            GitLabNotesApi.Request parent;
            boolean issue = GitLabMrResolver.isIssueSubject(subject);
            int iid;
            try {
                MrCoordinates item = issue
                        ? GitLabMrResolver.parseIssueSubjectExternalId(subject)
                        : GitLabMrResolver.parseSubjectExternalId(subject);
                iid = item.iid();
                if (access == null) access = gitlab.ofWorkspace(source.workspaceId(), source.connectionId());
                note = issue
                        ? GitLabNotesApi.issue(access, item, "/notes/{note}", noteId)
                        : GitLabNotesApi.mergeRequest(access, item, GitLabNotesApi.NOTE, noteId);
                user = GitLabNotesApi.account(access);
                parent = issue ? GitLabNotesApi.issue(access, item, "") : GitLabNotesApi.mergeRequest(access, item, "");
            } catch (RuntimeException unavailable) {
                outcomes.add(CopyUpdateReceipt.transientFailure(
                        copy.copyId(), "The correction request could not be prepared"));
                continue;
            }
            try {
                if (author == null) author = http.currentUser(user);
                GitLabNotesApi.Answer read = http.exchange(HttpMethod.GET, note, null);
                if (GitLabNotesApi.notFound(read)) {
                    outcomes.add(
                            http.readable(parent, iid)
                                    ? CopyUpdateReceipt.gone(copy.copyId(), "The provider copy no longer exists")
                                    : CopyUpdateReceipt.transientFailure(
                                            copy.copyId(), "The merge request could not be read"));
                    continue;
                }
                JsonNode found = read.json();
                if (found == null) {
                    outcomes.add(CopyUpdateReceipt.transientFailure(copy.copyId(), "Existing copy could not be read"));
                    continue;
                }
                if (GitLabDiscussionNotes.writtenByAnother(found, noteId, type, author)) {
                    outcomes.add(CopyUpdateReceipt.writtenByAnotherAccount(copy.copyId()));
                    continue;
                }
                String original = GitLabDiscussionNotes.text(found, "body");
                if (!GitLabDiscussionNotes.ownNote(found, noteId, type, author)
                        || original == null
                        || !delivered.test(original)) {
                    outcomes.add(
                            GitLabDiscussionNotes.unsupported(copy, "Existing copy authority could not be verified"));
                    continue;
                }
                try {
                    outcomes.add(correction.apply(copy, new OwnNote(note, access, noteId, type, author), original));
                } catch (OutboundEgressSuppressedException silenced) {
                    throw silenced;
                } catch (RuntimeException unknown) {
                    log.warn(
                            "GitLab copy correction outcome unknown: workspaceId={}, note={}",
                            source.workspaceId(),
                            noteId,
                            unknown);
                    outcomes.add(CopyUpdateReceipt.transientFailure(
                            copy.copyId(), "Provider correction outcome is unknown"));
                }
            } catch (OutboundEgressSuppressedException e) {
                throw e;
            } catch (RuntimeException e) {
                outcomes.add(CopyUpdateReceipt.failed(copy.copyId(), e, "Existing copy could not be read"));
            }
        }
        return List.copyOf(outcomes);
    }
}
