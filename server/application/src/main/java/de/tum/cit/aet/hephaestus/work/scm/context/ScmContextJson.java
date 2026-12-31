package de.tum.cit.aet.hephaestus.work.scm.context;

import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Comment;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Person;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenCommit;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The JSON writers that the work context sources share: clipped text, and a comment with its author's relation. */
final class ScmContextJson {

    private static final int MAX_BODY_CHARS = 1_000;

    private ScmContextJson() {}

    /** Names every item that the document at {@code file} shows under {@code key}, its id. */
    static void nameItems(ConversationContextRequest.Sources sources, JsonNode document, String key, String file) {
        document.findValues(key).forEach(id -> sources.scmItem(id.asLong(), file));
    }

    /** Names an item whose words the document at {@code file} holds, and its repository. */
    static void nameItem(ConversationContextRequest.Sources sources, Work item, String file) {
        sources.scmItem(item.id(), file);
        Long repository = item.repositoryId();
        if (repository != null) sources.repository(repository, file);
    }

    /** @return whether the body was clipped */
    static boolean putComment(ArrayNode into, @Nullable Person workAuthor, Comment comment, String body) {
        Person author = comment.author();
        Instant createdAt = comment.createdAt();
        ObjectNode c = into.addObject();
        c.put("author", author == null ? null : author.login());
        c.put("authorRelation", authorRelation(workAuthor, author));
        if (author != null && author.bot()) {
            c.put("bot", true);
        }
        c.put("createdAt", createdAt == null ? null : createdAt.toString());
        c.put("url", comment.url());
        // Not in the ledger yet carrying the marker: Hephaestus's note under an unmatched ref, or a person quoting one.
        if (body.contains(WorkspaceScmProjection.HEPHAESTUS_MARKER)) {
            c.put("quotesHephaestusMarker", true);
        }
        return putBody(c, body);
    }

    static void putCommit(ObjectNode into, WrittenCommit commit) {
        Instant authoredAt = commit.authoredAt();
        into.put("sha", commit.sha().substring(0, Math.min(7, commit.sha().length())));
        into.put("headline", commit.headline());
        into.put("url", commit.url());
        into.put("authoredAt", authoredAt == null ? null : authoredAt.toString());
    }

    /** Whether {@code author} wrote the work itself, by stored identity; unknown when either identity is missing. */
    private static String authorRelation(@Nullable Person workAuthor, @Nullable Person author) {
        Long workAuthorId = workAuthor == null ? null : workAuthor.id();
        Long authorId = author == null ? null : author.id();
        if (workAuthorId == null || authorId == null) {
            return "UNKNOWN";
        }
        return workAuthorId.equals(authorId) ? "WORK_AUTHOR" : "OTHER_PARTICIPANT";
    }

    /** @return whether the body was clipped — a condition past the cut is then unseen */
    static boolean putBody(ObjectNode entry, String body) {
        return putText(entry, "body", body);
    }

    static boolean putText(ObjectNode entry, String key, String text) {
        return putText(entry, key, text, MAX_BODY_CHARS);
    }

    /**
     * Puts {@code text} under {@code key}, clipped at {@code max} without splitting a surrogate pair, and marks a
     * clipped one with {@code <key>Truncated}.
     *
     * @return whether the text was clipped — a condition past the cut is then unseen
     */
    static boolean putText(ObjectNode entry, String key, String text, int max) {
        if (text.length() <= max) {
            entry.put(key, text);
            return false;
        }
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        entry.put(key, text.substring(0, end));
        entry.put(key + "Truncated", true);
        return true;
    }
}
