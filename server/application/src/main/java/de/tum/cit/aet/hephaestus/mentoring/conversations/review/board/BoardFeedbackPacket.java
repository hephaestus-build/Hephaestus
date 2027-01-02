package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardPost;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings.Found;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What the model reads to write the feedback of a board review, and each row that this rests on. The feedback rests on
 * everything that the model read, cited or not, so it goes when one of these rows goes.
 *
 * @param text the same rows always give the same text, so a changed text says that a row changed
 * @param citable the versions of Findings that the feedback may cite
 * @param reviews this review, and the previous one if the model reads a Finding of it
 * @param findings the versions of Findings that the feedback rests on
 * @param boardVersions the stored versions of the board that the feedback rests on
 */
public record BoardFeedbackPacket(
        String text, Set<UUID> citable, Set<UUID> reviews, Set<UUID> findings, Set<UUID> boardVersions) {
    /** The most characters of all Findings together. */
    static final int EVIDENCE = 12_288;

    /** The most Findings that the cause names as left out. It counts the others. */
    static final int NOT_SHOWN = 10;

    /** The most characters (code points) of what a left-out Finding says. */
    static final int NOT_SHOWN_STATEMENT = 120;

    /** The most places that one Finding quotes, and the most characters of each. */
    static final int PLACES = 3;

    static final int PLACE_QUOTE = 160;

    public BoardFeedbackPacket {
        citable = Set.copyOf(citable);
        reviews = Set.copyOf(reviews);
        findings = Set.copyOf(findings);
        boardVersions = Set.copyOf(boardVersions);
    }

    /** What the review before this one said. */
    record Previous(UUID review, List<Found> findings) {}

    /**
     * Takes the Findings of the review in order while they fit, and then those of the previous review.
     *
     * @return empty when no Finding of the review fits
     */
    static Optional<BoardFeedbackPacket> of(
            ObjectMapper json, UUID review, List<Found> current, @Nullable Previous previous) {
        var root = json.createObjectNode();
        var cause = root.putObject("CAUSE").put("review", review.toString());
        var evidence = root.putArray("EVIDENCE");
        var citable = new LinkedHashSet<UUID>();
        var findings = new LinkedHashSet<UUID>();
        var boardVersions = new LinkedHashSet<UUID>();
        var reviews = new LinkedHashSet<>(Set.of(review));
        var left = new ArrayList<Found>();
        int used = 0;
        for (var found : current) {
            var shown = shown(json, found, false);
            int size = json.writeValueAsString(shown).length();
            if (used + size > EVIDENCE) left.add(found);
            else {
                used += size;
                evidence.add(shown);
                citable.add(found.versionId());
            }
            // The cause tells of a Finding that does not fit, so the feedback rests on that one too.
            findings.add(found.versionId());
            boardVersions.add(found.boardVersion());
        }
        if (citable.isEmpty()) return Optional.empty();
        if (previous != null) {
            for (var found : previous.findings()) {
                // It was said again in the same words, so this review already shows it.
                if (findings.contains(found.versionId())) continue;
                var shown = shown(json, found, true);
                int size = json.writeValueAsString(shown).length();
                if (used + size > EVIDENCE) continue;
                used += size;
                evidence.add(shown);
                citable.add(found.versionId());
                findings.add(found.versionId());
                boardVersions.add(found.boardVersion());
                reviews.add(previous.review());
                cause.put("previousReview", previous.review().toString());
            }
        }
        if (!left.isEmpty()) {
            var named = cause.putArray("notShown");
            for (var found : left.subList(0, Math.min(left.size(), NOT_SHOWN))) {
                named.addObject()
                        .put("kind", kind(found))
                        .put("statement", shortened(found.statement(), NOT_SHOWN_STATEMENT));
            }
            cause.put("moreNotShown", Math.max(0, left.size() - NOT_SHOWN));
        }
        return Optional.of(
                new BoardFeedbackPacket(json.writeValueAsString(root), citable, reviews, findings, boardVersions));
    }

    private static String kind(Found found) {
        return found.positive() ? "STRENGTH" : "PROBLEM";
    }

    private static ObjectNode shown(ObjectMapper json, Found found, boolean earlier) {
        var text = json.createObjectNode()
                .put("id", found.versionId().toString())
                .put("earlierVersion", earlier)
                .put("kind", kind(found));
        if (found.severity() != null) text.put("severity", found.severity());
        text.put("statement", found.statement());
        if (found.explanation() != null) text.put("explanation", found.explanation());
        var places = text.putArray("places");
        found.quotes().stream()
                .filter(quote -> !quote.isBlank())
                .flatMap(quote -> quotable(quote, PLACE_QUOTE).stream())
                .distinct()
                .limit(PLACES)
                .forEach(places::add);
        return text;
    }

    /** The text cut to {@code max} code points, so a cut never splits a surrogate pair. */
    static String shortened(String text, int max) {
        return text.codePointCount(0, text.length()) <= max ? text : text.substring(0, text.offsetByCodePoints(0, max));
    }

    /**
     * The text cut to {@code max} code points, or empty when it grades: the model is asked to use it, and one such word
     * refuses the whole answer. The cut can also leave such a word at the end of a longer one.
     */
    private static Optional<String> quotable(String text, int max) {
        return Optional.of(text)
                .filter(whole -> !BoardFeedbackReply.grades(whole))
                .map(whole -> shortened(whole, max))
                .filter(cut -> !BoardFeedbackReply.grades(cut));
    }

    /**
     * The feedback that an answer becomes.
     *
     * @param request what names the run that wrote it
     */
    public BoardPost post(long workspace, long board, UUID review, UUID request, BoardFeedbackReply.Accepted reply) {
        var sources = new ArrayList<BoardPost.Source>();
        boardVersions.stream()
                .sorted()
                .forEach(version -> sources.add(new BoardPost.Source(BoardPost.Kind.BOARD_VERSION, version, false)));
        findings.stream()
                .sorted()
                .forEach(finding -> sources.add(new BoardPost.Source(
                        BoardPost.Kind.FINDING, finding, reply.citations().contains(finding))));
        return new BoardPost(workspace, board, review, request, reply.body(), reviews, sources);
    }

    @Override
    public String toString() {
        return "BoardFeedbackPacket[findings=" + findings.size() + "]";
    }
}
