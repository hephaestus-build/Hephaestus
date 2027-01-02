package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the Reviews said about the work of the person who asks, as that person may read it now. What is about them stays
 * theirs when they can no longer open the work, but then nothing names the work or quotes it. It asks the tools, so the
 * caller holds no transaction. The Checks of a board and of a trial are not here.
 */
public interface OwnChecks {
    /** The most that {@link #newest} gives at once. */
    int MAX = 100;

    /**
     * For a conversation with the person: newest first, without the questions that did not apply and the answers that
     * another one replaced. Work that a contributor keeps from AI is left out.
     */
    Newest newest(long workspaceId, long accountId, Instant since, int limit);

    /** Empty when it is gone, about somebody else, or never was. */
    Optional<Opened> one(long workspaceId, long accountId, UUID checkId);

    /** {@link #one} for a conversation with the person: empty also when a contributor keeps the work from AI. */
    Optional<Opened> oneForConversation(long workspaceId, long accountId, UUID checkId);

    /** @param withheld how many of the newest the conversation cannot use now */
    record Newest(List<OwnCheck> checks, int withheld, boolean hasMore) {
        public Newest {
            checks = List.copyOf(checks);
        }
    }

    /**
     * @param itemId the work, for what has to end when the work does. Nobody reads it: {@code work} says what may be named
     * @param question in the words that were answered
     * @param answer the chosen answer or the measured amount. Null when there is none
     * @param ended why it no longer counts, or null while it does
     * @param practices the keys of the practices that the question rests on, in their order
     * @param work null when the person cannot open it now
     */
    record OwnCheck(
            UUID id,
            UUID reviewId,
            long itemId,
            String question,
            Outcome outcome,
            @Nullable String answer,
            @Nullable String explanation,
            Instant recordedAt,
            @Nullable Ended ended,
            List<String> practices,
            @Nullable Work work) {
        public OwnCheck {
            practices = List.copyOf(practices);
        }
    }

    /**
     * @param workChanged whether the work is known to have another version now than the one that was read. False also when
     *     the person cannot open the work, because that alone would say something about it
     */
    record Opened(OwnCheck check, boolean workChanged, List<Said> findings, List<Quote> quotes) {
        public Opened {
            findings = List.copyOf(findings);
            quotes = List.copyOf(quotes);
        }
    }

    enum Outcome {
        MET,
        PARTLY_MET,
        NOT_MET,
        /** The question only informs, so no answer is better than another. */
        ANSWERED,
        NOT_APPLICABLE,
        INCONCLUSIVE
    }

    enum Ended {
        /** A newer Review answered the question again. */
        REPLACED,
        CORRECTED,
        WORK_CHANGED,
        NO_LONGER_ASKED
    }

    /** @param name its number as the tool writes it, or the kind of work that has no number. Never its title */
    record Work(
            long itemId,
            String name,
            @Nullable Integer number,
            @Nullable String url) {}

    /** What explains the answer, unless somebody withdrew it. */
    record Said(
            UUID findingId,
            UUID versionId,
            String statement,
            @Nullable String explanation) {}

    /** Words of the work that the answer rests on. A key in them shows only its form. */
    record Quote(
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable Integer from,
            @Nullable Integer to,
            String words) {}
}
