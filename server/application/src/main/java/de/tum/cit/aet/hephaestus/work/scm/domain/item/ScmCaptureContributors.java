package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Applies AI choice to the people whose content the selected SCM sources can export (ADR 0178 § Update — 2026-12-22).
 * A refusing subject refuses the capture: the item's author, or the reviewer of a submitted review, and for a diff or a
 * tree the pull request's author and the authors, committers and co-authors of its commits. Anyone else who refuses has
 * their own words left out. An assignee, a merger or a thread resolver is only named: see
 * {@link ScmCaptureConsent#requireNamed}. An erased author is known no more, so the work that carries their mark is
 * refused as a whole (#6208). No source checks past committers.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmCaptureContributors {
    private final UserRepository users;
    private final ScmCaptureConsent consent;
    private final WorkPeople stored;
    private final ScmRangeAuthors rangeAuthors;

    Function<User, ScmCaptureConsent.Contributor> contributorsFor(Collection<User> people) {
        return consent.contributorsFor(people);
    }

    ScmRangeAuthors.People commitPeople(PreparedReview range) {
        return rangeAuthors.of(range);
    }

    Optional<Set<PersonIdentity>> changeAuthors(PreparedReview range) {
        var people = commitPeople(range);
        if (!people.complete()) return Optional.empty();
        var rows = users.findAllById(List.copyOf(people.userIds()));
        if (rows.size() != people.userIds().size()) return Optional.empty();
        var contributor = consent.contributorsFor(rows);
        var authors = new HashSet<PersonIdentity>();
        for (var user : rows) {
            var person = contributor.apply(user);
            if (!consent.permitsChange(person)) return Optional.empty();
            authors.add(person.identity());
        }
        return Optional.of(Set.copyOf(authors));
    }

    /** Commit records are the messages of the diff's change authors, so one refusal keeps all of them out. */
    boolean permitsCommitRecords(
            Issue work,
            @Nullable PullRequestReview review,
            ScmRangeAuthors.People commitPeople,
            Collection<ScmCaptureConsent.Contributor> retained) {
        try {
            require(work, review, Set.of(PullRequestContentSource.DIFF), commitPeople, retained);
            return true;
        } catch (ItemCaptureException failure) {
            if (failure.code() != ItemCaptureCode.CONSENT_WITHHELD) throw failure;
            return false;
        }
    }

    /**
     * Refuses the capture when a subject refuses.
     *
     * @param commitPeople the people that the commits of the captured range name
     * @param retained the subjects an event review's occasion retained, also when they no longer appear on the work or
     *     in the mirror
     * @return the mirror ids of the people whose own words the capture leaves out
     */
    Set<Long> require(
            Issue work,
            @Nullable PullRequestReview review,
            Set<SourceKind> selected,
            ScmRangeAuthors.People commitPeople,
            Collection<ScmCaptureConsent.Contributor> retained) {
        if (work.isAuthoredTextErased() || (review != null && review.isAuthoredTextErased()))
            throw ScmCaptureConsent.withheld();
        List<User> subjects = new ArrayList<>();
        List<User> committers = new ArrayList<>();
        List<User> writers = new ArrayList<>();
        User author = review == null ? work.getAuthor() : review.getAuthor();
        if (author != null) subjects.add(author);
        // The reviewed head holds these people's changes, so a tree of it exports their work as the diff does.
        if (work instanceof PullRequest
                && (selected.contains(PullRequestContentSource.DIFF)
                        || selected.contains(RepositoryTreeContentSource.KIND))) {
            // On a submitted review the pull request's author is a subject of the change only.
            if (review != null && work.getAuthor() != null) subjects.add(work.getAuthor());
            var changed = new LinkedHashSet<Long>(stored.usersOf(work.getId(), Part.COMMIT_AUTHOR, Part.COMMITTER));
            changed.addAll(commitPeople.userIds());
            var wrote = new HashSet<Long>(commitPeople.userIds());
            wrote.removeAll(commitPeople.onlyCommitted());
            wrote.addAll(stored.usersOf(work.getId(), Part.COMMIT_AUTHOR));
            users.findAllById(List.copyOf(changed))
                    .forEach(user -> (wrote.contains(user.getId()) ? writers : committers).add(user));
            subjects.addAll(writers);
        }
        var named = new ArrayList<User>(work.getAssignees());
        if (work instanceof PullRequest pull && pull.getMergedBy() != null) named.add(pull.getMergedBy());
        if (selected.contains(ReviewThreadContentSource.KIND))
            users.findAllById(stored.usersOf(work.getId(), Part.THREAD)).forEach(named::add);

        var commenters = new LinkedHashSet<Long>();
        if (selected.contains(IssueContentSource.COMMENTS) || selected.contains(GeneralReviewCommentContentSource.KIND))
            commenters.addAll(stored.usersOf(work.getId(), Part.COMMENT));
        if (selected.contains(PullRequestContentSource.COMMENTS))
            commenters.addAll(stored.usersOf(work.getId(), Part.DIFF_COMMENT));
        if (selected.contains(ReviewThreadContentSource.KIND))
            commenters.addAll(stored.usersOf(work.getId(), Part.REVIEW));
        var others = new ArrayList<User>();
        users.findAllById(List.copyOf(commenters)).forEach(others::add);
        // On a submitted review the pull request's author is no subject, and the title and body are their words.
        if (review != null && work.getAuthor() != null) others.add(work.getAuthor());

        var people = new ArrayList<>(subjects);
        people.addAll(committers);
        people.addAll(named);
        people.addAll(others);
        var contributor = consent.contributorsFor(people);
        var required = new ArrayList<>(subjects.stream().map(contributor).toList());
        required.addAll(retained);
        // Their choice counts, but Git names somebody else as the author. Last, so that an author stays one.
        var onlyCommitted =
                committers.stream().map(user -> contributor.apply(user).named()).toList();
        required.addAll(onlyCommitted);
        consent.requireContributors(required);
        consent.requireNamed(named.stream().map(contributor).toList());
        // Nobody refused, so the capture may read the change of these people. The author of the pull request, and a
        // reviewer, can have made none of it.
        consent.recordChangeMakers(Stream.concat(writers.stream().map(contributor), onlyCommitted.stream())
                .toList());
        return others.stream()
                .filter(user -> !consent.admits(contributor.apply(user)))
                .map(User::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** The people an occasion retained who are no subjects of it; see {@link ScmCaptureConsent#requireNamed}. */
    void requireNamed(Collection<ScmCaptureConsent.Contributor> retained) {
        consent.requireNamed(retained);
    }

    /** Whether AI may read this person's words outside a capture; see {@link ScmCaptureConsent#mayRead}. */
    boolean mayRead(ScmCaptureConsent.Contributor contributor) {
        return consent.mayRead(contributor);
    }

    /** Whether the words of this retained person may be captured, decided by the identity the occasion kept. */
    boolean admits(ScmCaptureConsent.Contributor retained) {
        return consent.admits(retained);
    }
}
