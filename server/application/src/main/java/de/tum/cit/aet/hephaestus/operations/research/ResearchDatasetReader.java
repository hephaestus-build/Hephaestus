package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.research.ResearchRows.ItemRow;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPractices;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults.ResultRow;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipPageQuery;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reads one workspace's research rows for the authorised participants from a single snapshot.
 * Reviews, the Mentor, FeedbackPractices and Work each answer for their own rows inside this transaction, and Reviews and the
 * Mentor apply their audience rule and their redaction first. {@link ResearchDatasetAssembler} decides what of these
 * rows the file holds. The number of statements does not depend on the number of participants or reviews. The Mentor
 * reads its feedback in pages, with two statements for each page.
 *
 * <p>Results are not filtered by {@code evidence_version}: migrated version-0 history is part of the
 * dataset and keeps its own honest markers.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchDatasetReader {
    /** The most results, and the most feedback, that one export holds. */
    static final int RESULT_LIMIT = 200_000;

    static final int FEEDBACK_LIMIT = 100_000;

    private final ResearchDatasetRepository rows;
    private final MembershipPageQuery members;
    private final ResearchParticipationQuery consent;
    private final ResearchResults results;
    private final MentorFigures mentor;
    private final Reviews reviews;
    private final FeedbackPractices practices;
    private final WorkItems workItems;

    /**
     * The grants and the rows they authorise come from the same snapshot. The window is half-open, {@code [from, to)}.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 300)
    public ResearchSnapshot read(long workspaceId, Instant from, Instant to) {
        var question = consent.currentQuestion()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "This instance does not run a research program."));
        Instant cutoff = rows.cutoff();
        if (to.isAfter(cutoff.plusSeconds(86_400))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The window cannot end after today.");
        }
        Map<Long, Long> grants = consent.currentGrants(members.accountIdsEverJoined(workspaceId));
        var found = results.read(workspaceId, grants.keySet(), from, to, RESULT_LIMIT)
                .orElseThrow(ResearchDatasetReader::tooMany);
        var feedback = mentor.forResearch(workspaceId, grants.keySet(), from, to, FEEDBACK_LIMIT)
                .orElseThrow(ResearchDatasetReader::tooMany);
        // A review enters through these rows only, so no team review and no private review does.
        var reviewed = reviews.forResearch(
                workspaceId,
                Stream.concat(
                                found.results().stream().map(ResultRow::reviewId),
                                feedback.feedback().stream().map(FeedbackRow::reviewId))
                        .collect(Collectors.toSet()));
        var read = ResearchRows.NONE
                .withResults(found.results())
                .withProblems(found.problems())
                .withFeedback(feedback.feedback())
                .withBasis(feedback.basis())
                .withDecisions(feedback.decisions())
                .withResponses(feedback.responses())
                .withReviews(reviewed.reviews())
                .withReviewPractices(reviewed.practices());
        read = withPractices(workspaceId, read);
        var itemIds = Stream.concat(
                        read.results().stream().map(ResultRow::itemId),
                        read.feedback().stream().map(FeedbackRow::itemId).filter(Objects::nonNull))
                .collect(Collectors.toSet());
        var kinds = workItems.kinds(workspaceId, itemIds);
        if (!kinds.keySet().equals(itemIds)) {
            throw new IllegalStateException("The research dataset could not resolve its items.");
        }
        read = read.withItems(kinds.entrySet().stream()
                .map(item -> new ItemRow(item.getKey(), item.getValue()))
                .toList());
        return new ResearchSnapshot(workspaceId, cutoff, question, grants, read);
    }

    private static ResponseStatusException tooMany() {
        return new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_CONTENT, "The window holds too many records. Choose a shorter window.");
    }

    /** Adds the practices and versions that the results and the reviews name, and what this release ships. */
    private ResearchRows withPractices(long workspaceId, ResearchRows read) {
        var practiceIds = Stream.concat(
                        read.results().stream().map(ResultRow::practiceId),
                        read.reviewPractices().stream().map(ReviewPracticeRow::practiceId))
                .collect(Collectors.toSet());
        var versionIds = Stream.concat(
                        read.results().stream().map(ResultRow::practiceVersionId),
                        read.reviewPractices().stream().map(ReviewPracticeRow::practiceVersionId))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return read.withBundle(practices.bundleMatches(workspaceId, practiceIds, versionIds));
    }
}
