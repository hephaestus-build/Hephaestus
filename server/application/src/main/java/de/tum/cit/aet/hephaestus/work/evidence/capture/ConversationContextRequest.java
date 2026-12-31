package de.tum.cit.aet.hephaestus.work.evidence.capture;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A Hephaestus turn's request for its context documents.
 *
 * @param access which sources may supply this turn
 * @param sources hears each source whose words a content source writes into a document
 */
public record ConversationContextRequest(
        long workspaceId,
        long developerId,
        UUID threadId,
        @Nullable UUID stimulusEntryId,
        Access access,
        Sources sources) {

    /** A grant permits only the sources named by its terms. Only an app turn has full access. */
    public enum Access {
        WORKSPACE,
        GRANTED,
        FULL
    }

    /**
     * Hears the sources of the documents. The turn binds each one to its attempt before the documents leave the server,
     * so an erasure of the source finds what the attempt wrote ({@code ConversationBasis}).
     */
    public interface Sources {
        /** A source that hears nothing: a build whose documents no conversation stores. */
        Sources NONE = new Sources() {};

        /**
         * A mirrored Outline document ({@code outline.document.id}) whose words the document at {@code file} holds.
         */
        default void outlineDocument(long documentId, String file) {}

        default void documentItem(long itemId, String file) {}

        /** A mirrored repository ({@code repository.id}) whose words the document at {@code file} holds. */
        default void repository(long repositoryId, String file) {}

        /**
         * An issue or a pull request ({@code issue.id}) whose words the document at {@code file} holds: its own, or
         * those of a comment, a review or a commit on it.
         */
        default void scmItem(long itemId, String file) {}

        /** A chat thread ({@code slack.thread.id}) whose messages the document at {@code file} holds. */
        default void chatThread(long threadId, String file) {}

        /** A result ({@code result.id}) whose words the document at {@code file} holds. */
        default void result(UUID resultId, String file) {}

        /** A piece of feedback ({@code feedback.id}) whose words the document at {@code file} holds. */
        default void feedback(UUID feedbackId, String file) {}

        /**
         * Whether the turn reads entries from every surface. By default, a turn reads only its own surface.
         * It gets no feedback words from conversation answers because an answer can be on another surface
         * (ADR 0123 decision 4).
         */
        default boolean everySurface() {
            return false;
        }
    }

    public ConversationContextRequest {
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(threadId, "threadId");
        if (workspaceId <= 0 || developerId <= 0) {
            throw new IllegalArgumentException("Workspace and developer ids must be positive");
        }
    }
}
