package de.tum.cit.aet.hephaestus.connections.contract.outline;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One comment on a document, and the writes on it, as the user of the API key. A failed call throws. Its cause is the
 * answer of Outline, if there was one. Each write leaves once and asks {@code admit} before, which throws to stop it.
 *
 * <p>A text is a list of plain paragraphs. Outline gets no markdown: it downloads each image that markdown names.
 */
public interface OutlineComments {
    /**
     * @param parent the comment that starts the thread; null when this one starts it
     * @param reactions the users by emoji
     */
    record Comment(
            String id,
            String document,
            @Nullable String parent,
            String author,
            String text,
            Map<String, Set<String>> reactions) {
        @Override
        public String toString() {
            return "Comment[redacted]";
        }
    }

    /** Empty only when Outline itself answers that it has no such comment. */
    Optional<Comment> find(Access access, UUID comment);

    /** @param id the id of the new comment. Outline refuses a second comment with the same id */
    void reply(Access access, UUID id, UUID document, UUID parent, List<String> paragraphs, Runnable admit);

    void edit(Access access, UUID comment, List<String> paragraphs, Runnable admit);

    void delete(Access access, UUID comment, Runnable admit);

    /** Outline keeps one reaction for each user and emoji, so a second one changes nothing. */
    void react(Access access, UUID comment, String emoji, Runnable admit);

    void unreact(Access access, UUID comment, String emoji, Runnable admit);
}
