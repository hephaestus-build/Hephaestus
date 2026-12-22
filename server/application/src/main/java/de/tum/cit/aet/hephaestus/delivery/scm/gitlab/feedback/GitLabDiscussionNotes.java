package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyForm;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNote;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Reads GitLab's notes, discussions and diff positions, builds note paths, and builds the receipts of an edited or
 * unsupported note, for the GitLab writers of this package, without a provider call.
 */
public final class GitLabDiscussionNotes {

    static final String DISCUSSION_GID = "gid://gitlab/Discussion/";

    static final Pattern SEGMENT = Pattern.compile("[0-9A-Za-z]{1,128}");

    // The note models a feedback copy can have been recorded as, each with its REST id.
    static final Pattern NOTE_REF = Pattern.compile("gid://gitlab/(Note|DiscussionNote|DiffNote)/([1-9][0-9]{0,17})");

    // A generic 404 proves absence only when the merge request is still readable.
    static final Pattern NOTE_ABSENT = Pattern.compile("\\{\\s*\"message\"\\s*:\\s*\"404 Not found\"\\s*}");

    private GitLabDiscussionNotes() {}

    // A reply can turn a Note into a DiscussionNote without changing its numeric ID.
    public static boolean identifies(String globalId, long noteId) {
        var match = NOTE_REF.matcher(globalId);
        return match.matches() && Long.parseLong(match.group(2)) == noteId;
    }

    record CommandDiscussion(String id, boolean internal) {}

    static CommandDiscussion commandDiscussion(Map<?, ?> note, @Nullable String discussionId) {
        if (!(note.get("internal") instanceof Boolean internal)
                || !Boolean.FALSE.equals(note.get("system"))
                || discussionId == null
                || !discussionId.startsWith(DISCUSSION_GID)
                || !SEGMENT.matcher(discussionId.substring(DISCUSSION_GID.length()))
                        .matches())
            throw new FeedbackDeliveryException(CopyNotSentReason.COMMAND_INVALID, "Incomplete command discussion");
        return new CommandDiscussion(discussionId, internal);
    }

    static String summaryKey(SummaryContent summary) {
        return Objects.requireNonNull(
                ScmFeedbackFormatter.lastDeliveryKey(Objects.requireNonNull(summary.writeMarker())));
    }

    static boolean sameDiscussion(JsonNode actual, @Nullable Object expected) {
        return expected == null ? actual.isNull() : actual.isString() && expected.equals(actual.asString());
    }

    static boolean sameDraftPosition(JsonNode actual, @Nullable Object expected) {
        // GitLab answers a draft without a position with a position whose type is "text" and whose location is null.
        if (expected == null)
            return actual.isNull()
                    || actual.isMissingNode()
                    || (actual.isObject()
                            && actual.properties().stream()
                                    .allMatch(entry -> entry.getValue().isNull()
                                            || entry.getKey().equals("position_type")));
        var wanted = GitLabNotesApi.MAPPER.valueToTree(expected);
        return wanted.properties().stream().allMatch(entry -> entry.getValue().equals(actual.path(entry.getKey())));
    }

    static @Nullable CopyForm copyForm(Map<?, ?> note, String body, LineNote item, FeedbackTarget target) {
        ItemVersion version = target.version();
        FeedbackAnchor diff = item.anchor();
        String revision = diff.side() == CitationSide.OLD ? version.baseVersion() : ScmVersion.reviewedHead(version);
        if (diff.endLine() != null && diff.side() == null) return null;
        // Only a position the response answered with null proves an ordinary comment; a missing one
        // proves nothing.
        boolean unpositioned = note.containsKey("position") && note.get("position") == null;
        if (unpositioned && ScmFeedbackFormatter.carries(body, item.writeMarker())) {
            return CopyForm.FILE_NOTE;
        }
        boolean lineCopy = diff.endLine() != null
                && revision != null
                && ScmFeedbackFormatter.carries(body, item.writeMarker())
                && note.get("position") instanceof Map<?, ?> position
                && diff.path().equals(position.get(diff.side() == CitationSide.OLD ? "oldPath" : "newPath"))
                && position.get(diff.side() == CitationSide.OLD ? "oldLine" : "newLine") instanceof Number line
                && line.intValue() == diff.endLine()
                && position.get("diffRefs") instanceof Map<?, ?> diffRefs
                && Objects.equals(version.baseVersion(), diffRefs.get("baseSha"))
                && Objects.equals(ScmVersion.reviewedHead(version), diffRefs.get("headSha"))
                && diffRefs.get("startSha") instanceof String startSha
                && GitLabLineNoteWriter.COMMIT_SHA.matcher(startSha).matches();
        return lineCopy ? CopyForm.LINE_NOTE : null;
    }

    static boolean placesRange(String body, LineNote item) {
        return item.anchor().ranged()
                && ScmFeedbackFormatter.carries(body, GitLabLineNoteWriter.RANGE_PLACEMENT)
                && ScmFeedbackFormatter.carries(body, item.writeMarker());
    }

    static String encodedPath(String path) {
        return Arrays.stream(path.split("/", -1))
                .map(segment ->
                        URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"))
                .collect(Collectors.joining("/"));
    }

    static boolean ownNote(JsonNode note, long id, String type, long author) {
        return sameNote(note, id, type)
                && note.path("author").path("id").isIntegralNumber()
                && note.path("author").path("id").longValue() == author;
    }

    /** Whether this is the recorded note, and GitLab names another account than {@code account} as its author. */
    static boolean writtenByAnother(JsonNode note, long id, String type, long account) {
        return sameNote(note, id, type)
                && note.path("author").path("id").isIntegralNumber()
                && note.path("author").path("id").longValue() != account;
    }

    // A reply can turn a plain Note into a DiscussionNote without changing its identity or author.
    private static boolean sameNote(JsonNode note, long id, String type) {
        return note.path("id").isIntegralNumber()
                && note.path("id").longValue() == id
                && ("Note".equals(type)
                        ? note.path("type").isNull() || "DiscussionNote".equals(text(note, "type"))
                        : type.equals(text(note, "type")))
                && note.path("system").isBoolean()
                && !note.path("system").booleanValue();
    }

    // The receipt keeps the identity and address the copy was delivered under.
    static CopyUpdateReceipt edited(CopyReceipt copy) {
        return new CopyUpdateReceipt(
                copy.copyId(), CopyUpdateKind.EDITED, copy.externalRef(), copy.externalUrl(), null);
    }

    static CopyUpdateReceipt unsupported(CopyReceipt copy, String reason) {
        return new CopyUpdateReceipt(
                copy.copyId(), CopyUpdateKind.UNSUPPORTED, copy.externalRef(), copy.externalUrl(), reason);
    }

    static @Nullable Integer line(JsonNode node, String field) {
        return node.path(field).isIntegralNumber() ? node.path(field).intValue() : null;
    }

    static @Nullable String text(JsonNode node, String field) {
        return node.path(field).isString() ? node.path(field).asString() : null;
    }
}
