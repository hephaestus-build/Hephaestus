package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Enforces consent for every known human whose own work or messages the selected SCM content can export: the item's
 * people, the authors of its comments and reviews, and, for a diff or a tree capture, the authors, committers and
 * co-authors of the pull request's commits. An erased author is known no more, so the work that carries their mark is
 * refused as a whole (#6208). No source checks past committers (ADR 0178 § Update — 2026-12-09).
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCaptureContributors {
    private final UserRepository users;
    private final ScmCaptureConsent consent;
    private final ScmContributorQueryRepository queries;

    boolean permitsCommitRecords(
            Issue work, @Nullable PullRequestReview review, Collection<ScmCaptureConsent.Contributor> retained) {
        try {
            require(work, review, Set.of(PullRequestContentSource.DIFF), retained);
            return true;
        } catch (ItemCaptureException failure) {
            if (failure.code() != ItemCaptureCode.CONSENT_WITHHELD) throw failure;
            return false;
        }
    }

    /**
     * @param retained the people whose identities and words an event review's occasion retained, also when they no
     *     longer appear on the work or in the mirror
     */
    void require(
            Issue work,
            @Nullable PullRequestReview review,
            Set<SourceKind> selected,
            Collection<ScmCaptureConsent.Contributor> retained) {
        if (work.isAuthoredTextErased() || (review != null && review.isAuthoredTextErased()))
            throw ScmCaptureConsent.withheld();
        List<User> contributors = new ArrayList<>(work.getAssignees());
        if (work.getAuthor() != null) contributors.add(work.getAuthor());
        if (review != null && review.getAuthor() != null) contributors.add(review.getAuthor());
        if (work instanceof PullRequest pull && pull.getMergedBy() != null) contributors.add(pull.getMergedBy());
        List<Long> ids = new ArrayList<>();
        if (selected.contains(IssueContentSource.COMMENTS) || selected.contains(GeneralReviewCommentContentSource.KIND))
            ids.addAll(queries.issueCommentAuthors(work.getId()));
        if (selected.contains(PullRequestContentSource.COMMENTS) || selected.contains(ReviewThreadContentSource.KIND))
            ids.addAll(queries.reviewCommentAuthors(work.getId()));
        if (selected.contains(GeneralReviewCommentContentSource.KIND)
                || selected.contains(ReviewThreadContentSource.KIND)) ids.addAll(queries.reviewAuthors(work.getId()));
        if (selected.contains(ReviewThreadContentSource.KIND)) ids.addAll(queries.threadResolvers(work.getId()));
        // The reviewed head holds these people's changes, so a tree of it exports their work as the diff does.
        if (work instanceof PullRequest
                && (selected.contains(PullRequestContentSource.DIFF)
                        || selected.contains(RepositoryTreeContentSource.KIND)))
            ids.addAll(queries.diffContributors(work.getId()));
        users.findAllById(ids.stream().distinct().toList()).forEach(contributors::add);
        var everyone = new ArrayList<ScmCaptureConsent.Contributor>();
        contributors.forEach(user -> everyone.add(ScmCaptureConsent.Contributor.of(user)));
        everyone.addAll(retained);
        consent.requireContributors(everyone);
    }
}
