package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardPost;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads.SealedBoardCheck;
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
 * @param citable the checks that the feedback may cite
 * @param reviews this review, and the previous one if the model reads a check of it
 */
public record BoardFeedbackPacket(
        String text, Set<UUID> citable, Set<UUID> reviews, Set<UUID> checks, Set<UUID> versions) {
    /** The most characters of all checks together. */
    static final int EVIDENCE = 12_288;

    /** The most checks that the cause names as left out. It counts the others. */
    static final int NOT_SHOWN = 10;

    /** The most characters (code points) of a left-out check's summary, and of its practice's name. */
    static final int NOT_SHOWN_SUMMARY = 120;

    static final int NOT_SHOWN_NAME = 60;

    /** The most places that one problem quotes, or a check without a problem, and the most characters of each. */
    static final int PLACES = 3;

    static final int PLACE_QUOTE = 160;

    public BoardFeedbackPacket {
        citable = Set.copyOf(citable);
        reviews = Set.copyOf(reviews);
        checks = Set.copyOf(checks);
        versions = Set.copyOf(versions);
    }

    /**
     * Takes the checks of the review in order while they fit, and then those of the previous review.
     *
     * @return empty when no check of the review fits
     */
    static Optional<BoardFeedbackPacket> of(
            ObjectMapper json, UUID review, List<SealedBoardCheck> current, @Nullable PreviousBoardReview previous) {
        var root = json.createObjectNode();
        var cause = root.putObject("CAUSE").put("review", review.toString());
        var evidence = root.putArray("EVIDENCE");
        var citable = new LinkedHashSet<UUID>();
        var checks = new LinkedHashSet<UUID>();
        var versions = new LinkedHashSet<UUID>();
        var reviews = new LinkedHashSet<>(Set.of(review));
        var left = new ArrayList<SealedBoardCheck>();
        int used = 0;
        for (var row : current) {
            var check = check(json, row, false);
            int size = json.writeValueAsString(check).length();
            if (used + size > EVIDENCE) left.add(row);
            else {
                used += size;
                evidence.add(check);
                citable.add(row.check().id());
            }
            // The cause tells of a check that does not fit, so the feedback rests on that one too.
            checks.add(row.check().id());
            versions.add(row.versionId());
        }
        if (citable.isEmpty()) return Optional.empty();
        if (previous != null) {
            for (var row : previous.checks()) {
                var check = check(json, row, true);
                int size = json.writeValueAsString(check).length();
                if (used + size > EVIDENCE) continue;
                used += size;
                evidence.add(check);
                citable.add(row.check().id());
                checks.add(row.check().id());
                versions.add(row.versionId());
                reviews.add(previous.reviewId());
                cause.put("previousReview", previous.reviewId().toString());
            }
        }
        if (!left.isEmpty()) {
            var named = cause.putArray("notShown");
            for (var row : left.subList(0, Math.min(left.size(), NOT_SHOWN))) {
                var candidate = row.check().candidate();
                practice(named.addObject(), row, NOT_SHOWN_NAME)
                        .put("outcome", candidate.outcome().name())
                        .put("summary", shortened(candidate.summary(), NOT_SHOWN_SUMMARY));
            }
            cause.put("moreNotShown", Math.max(0, left.size() - NOT_SHOWN));
        }
        return Optional.of(new BoardFeedbackPacket(json.writeValueAsString(root), citable, reviews, checks, versions));
    }

    private static ObjectNode check(ObjectMapper json, SealedBoardCheck row, boolean earlier) {
        var candidate = row.check().candidate();
        var text = json.createObjectNode().put("id", row.check().id().toString());
        practice(text, row, Integer.MAX_VALUE)
                .put("earlierVersion", earlier)
                .put("outcome", candidate.outcome().name())
                .put("summary", candidate.summary())
                .put("explanation", candidate.explanation());
        var problems = text.putArray("problems");
        for (var problem : row.check().problems()) {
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
    private static ObjectNode practice(ObjectNode text, SealedBoardCheck row, int max) {
        text.put("practice", row.check().candidate().practiceId());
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
        // The deletion of a version holds the version before its checks, so the insert takes them in this order.
        versions.stream()
                .sorted()
                .forEach(version -> sources.add(new BoardPost.Source(BoardPost.Kind.VERSION, version, false)));
        checks.stream()
                .sorted()
                .forEach(check -> sources.add(new BoardPost.Source(
                        BoardPost.Kind.CHECK, check, reply.citations().contains(check))));
        return new BoardPost(workspace, board, review, request, reply.body(), reviews, sources);
    }

    @Override
    public String toString() {
        return "BoardFeedbackPacket[checks=" + checks.size() + "]";
    }
}
