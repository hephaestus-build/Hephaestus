package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueMentions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmCapturedWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Selects the repository and contributors for a pinned item or a retained occasion. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmWorkCapture {
    private final LinkedWorkItemContentSource linked;
    private final ScmCaptureContributors contributors;
    private final ReviewRepositoryPreparer preparer;
    private final ScmWorkLookup workLookup;
    private final ScmItemAccess items;
    private final ScmRetainedOccasionEvidence occasionEvidence;

    /** Names {@code people} as contributors, with one read of their providers. */
    Function<ProviderUser, ScmCaptureConsent.Contributor> contributorsFor(Collection<ProviderUser> people) {
        return contributors.contributorsFor(people);
    }

    /** The item kinds whose event reviews read only what their occasion retained. */
    static boolean retains(ItemKind kind) {
        return kind.isChange() || kind.equals(ScmItemEvents.PULL_REQUEST_REVIEW);
    }

    /** Whether a review of this kind reads the commits of a pull request. */
    boolean readsCommits(ItemKind kind) {
        return retains(kind) && preparer.isEnabled();
    }

    /** The reviewed repository of {@code pinned}: the occasion's work for an event review, else the current work. */
    ReviewRepositoryPreparer.Remote reviewedRepository(ItemSnapshot pinned, @Nullable UUID eventId) {
        var item = pinned.item();
        if (eventId != null)
            return preparer.remote(
                    pinned, occasionEvidence.occasion(item, eventId).work());
        var current = workLookup.current(item);
        return preparer.remote(pinned, captured(current));
    }

    private static ScmCapturedWork captured(ScmWorkLookup.Work work) {
        return ScmCapturedWork.of(work.work(), work.change(), work.review());
    }

    Optional<Set<PersonIdentity>> changeAuthors(ItemSnapshot pinned) {
        var remote = reviewedRepository(pinned, null);
        return preparer.inMirror(remote).flatMap(contributors::changeAuthors);
    }

    /** The issues that the words of {@code pinned} name, also in its commit messages if {@code commits} asks for them. */
    IssueMentions issueMentions(ItemSnapshot pinned, boolean commits) {
        var remote = reviewedRepository(pinned, null);
        return linked.mentions(
                remote.work(), commits ? preparer.inMirror(remote).orElse(null) : null);
    }

    /** Fetches only a range that the mirror lacks; the caller runs it with no transaction. Returns whether it fetched. */
    boolean fetchMissing(ReviewRepositoryPreparer.Remote reviewed) {
        if (preparer.inMirror(reviewed).isPresent()) return false;
        preparer.fetch(reviewed);
        return true;
    }

    /** A review takes its title from the pull request. Only the author's consent lets the model read it. */
    Map<Long, ItemLabel> modelLabels(Map<Long, ItemLabel> labels, Collection<ItemRef> refs) {
        var readable = new HashMap<>(labels);
        var titled = refs.stream()
                .filter(ref -> ref.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW) && labels.containsKey(ref.itemId()))
                .toList();
        var reviews =
                workLookup.reviews(titled.stream().map(ref -> items.rowId(ref)).collect(Collectors.toSet()));
        var contributor = contributors.contributorsFor(reviews.values().stream()
                .map(StoredReview::changeAuthor)
                .filter(Objects::nonNull)
                .toList());
        for (var ref : titled) {
            var review = reviews.get(items.rowId(ref));
            var author = review == null ? null : review.changeAuthor();
            if (author == null || !contributors.mayRead(contributor.apply(author)))
                readable.computeIfPresent(ref.itemId(), (id, label) -> label.withoutTitle());
        }
        return Map.copyOf(readable);
    }

    /** Refuses to read work whose connection or people changed since it was pinned. */
    static void requireUnchanged(ItemSnapshot pinned, ItemSnapshot verified) {
        if (!Objects.equals(verified.integration(), pinned.integration())
                || !verified.roles().equals(pinned.roles())) throw ScmVersion.versionUnavailable();
    }
}
