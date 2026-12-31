package de.tum.cit.aet.hephaestus.mentor.review.board;

import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedBoardResult;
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
 * @param citable the results that the feedback may cite
 * @param reviews this review, and the previous one if the model reads a result of it
 */
public record BoardFeedbackPacket(
        String text, Set<UUID> citable, Set<UUID> reviews, Set<UUID> results, Set<UUID> versions) {
    /** The most characters of all observations together. */
    static final int EVIDENCE = 12_288;

    /** The most observations that the cause names as left out. It counts the others. */
    static final int NOT_SHOWN = 10;

    /** The most characters (code points) of a left-out observation's summary, and of its practice's name. */
    static final int NOT_SHOWN_SUMMARY = 120;

    static final int NOT_SHOWN_NAME = 60;

    /** The most places that one problem quotes, or an observation without a problem, and the most characters of each. */
    static final int PLACES = 3;

    static final int PLACE_QUOTE = 160;

    public BoardFeedbackPacket {
        citable = Set.copyOf(citable);
        reviews = Set.copyOf(reviews);
        results = Set.copyOf(results);
        versions = Set.copyOf(versions);
    }

    /**
     * Takes the observations of the review in order while they fit, and then those of the previous review.
     *
     * @return empty when no observation of the review fits
     */
    static Optional<BoardFeedbackPacket> of(
            ObjectMapper json, UUID review, List<SealedBoardResult> current, @Nullable PreviousBoardReview previous) {
        var root = json.createObjectNode();
        var cause = root.putObject("CAUSE").put("review", review.toString());
        var evidence = root.putArray("EVIDENCE");
        var citable = new LinkedHashSet<UUID>();
        var results = new LinkedHashSet<UUID>();
        var versions = new LinkedHashSet<UUID>();
        var reviews = new LinkedHashSet<>(Set.of(review));
        var left = new ArrayList<SealedBoardResult>();
        int used = 0;
        for (var row : current) {
            var observation = observation(json, row, false);
            int size = json.writeValueAsString(observation).length();
            if (used + size > EVIDENCE) left.add(row);
            else {
                used += size;
                evidence.add(observation);
                citable.add(row.result().id());
            }
            // The cause tells of an observation that does not fit, so the feedback rests on that one too.
            results.add(row.result().id());
            versions.add(row.versionId());
        }
        if (citable.isEmpty()) return Optional.empty();
        if (previous != null) {
            for (var row : previous.results()) {
                var observation = observation(json, row, true);
                int size = json.writeValueAsString(observation).length();
                if (used + size > EVIDENCE) continue;
                used += size;
                evidence.add(observation);
                citable.add(row.result().id());
                results.add(row.result().id());
                versions.add(row.versionId());
                reviews.add(previous.reviewId());
            }
        }
        if (reviews.size() > 1) cause.put("previousReview", previous.reviewId().toString());
        if (!left.isEmpty()) {
            var named = cause.putArray("notShown");
            for (var row : left.subList(0, Math.min(left.size(), NOT_SHOWN))) {
                var candidate = row.result().candidate();
                practice(named.addObject(), row, NOT_SHOWN_NAME)
                        .put("outcome", candidate.outcome().name())
                        .put("summary", shortened(candidate.summary(), NOT_SHOWN_SUMMARY));
            }
            cause.put("moreNotShown", Math.max(0, left.size() - NOT_SHOWN));
        }
        return Optional.of(new BoardFeedbackPacket(json.writeValueAsString(root), citable, reviews, results, versions));
    }

    private static ObjectNode observation(ObjectMapper json, SealedBoardResult row, boolean earlier) {
        var candidate = row.result().candidate();
        var text = json.createObjectNode().put("id", row.result().id().toString());
        practice(text, row, Integer.MAX_VALUE)
                .put("earlierVersion", earlier)
                .put("outcome", candidate.outcome().name())
                .put("summary", candidate.summary())
                .put("explanation", candidate.explanation());
        var problems = text.putArray("problems");
        for (var problem : row.result().problems()) {
            var each = problems.addObject()
                    .put("summary", problem.candidate().summary())
                    .put("explanation", problem.candidate().explanation())
                    .put("nextStep", problem.candidate().nextStep());
            places(each, problem.candidate().citations());
        }
        // Without a problem, the feedback can still name what the work does well, with its place.
        if (problems.isEmpty()) places(text, row.citations());
        return text;
    }

    /** Puts the practice's name beside its number. */
    private static ObjectNode practice(ObjectNode text, SealedBoardResult row, int max) {
        text.put("practice", row.result().candidate().practiceId());
        Optional.ofNullable(row.practiceName())
                .flatMap(name -> quotable(name, max))
                .ifPresent(name -> text.put("practiceName", name));
        return text;
    }

    /** The cited lines of the work, as captured: with the label of their element, or {@code (empty)} for its gap. */
    private static void places(ObjectNode text, List<EvidenceCitation> citations) {
        var places = text.putArray("places");
        citations.stream()
                .map(EvidenceCitation::shownQuote)
                .filter(quote -> !quote.isBlank())
                .flatMap(quote -> quotable(quote, PLACE_QUOTE).stream())
                .distinct()
                .limit(PLACES)
                .forEach(places::add);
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
        // The deletion of a version holds the version before its results, so the insert takes them in this order.
        versions.stream()
                .sorted()
                .forEach(version -> sources.add(new BoardPost.Source(BoardPost.Kind.VERSION, version, false)));
        results.stream()
                .sorted()
                .forEach(result -> sources.add(new BoardPost.Source(
                        BoardPost.Kind.RESULT, result, reply.citations().contains(result))));
        return new BoardPost(workspace, board, review, request, reply.body(), reviews, sources);
    }

    @Override
    public String toString() {
        return "BoardFeedbackPacket[results=" + results.size() + "]";
    }
}
