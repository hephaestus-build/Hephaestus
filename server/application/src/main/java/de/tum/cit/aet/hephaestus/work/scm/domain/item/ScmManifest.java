package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor.Words;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Native addresses and references for a repository source. The connection selects the grammar. */
public interface ScmManifest extends IntegrationManifest {
    static Optional<ScmManifest> find(IntegrationManifestRegistry manifests, IntegrationKind kind) {
        return manifests.manifestFor(kind).filter(ScmManifest.class::isInstance).map(ScmManifest.class::cast);
    }

    Optional<WorkAddress> workAddress(Page page);

    String nativeNumber(ItemKind kind, int number);

    default String subject(String path, ItemKind kind, int number) {
        return path + nativeNumber(kind, number);
    }

    default Words teamName() {
        return new Words("team", "teams");
    }

    /** The codes are those of {@code ActivityKind}. Only the word for the reviewed work differs between the tools. */
    static List<ActivityWord> activityWords(Words reviewed) {
        var work = ScmItemEvents.PULL_REQUEST;
        var issue = ScmItemEvents.ISSUE;
        return List.of(
                new ActivityWord("PULL_REQUEST_OPENED", work, "opened", counted("opened", reviewed)),
                new ActivityWord("PULL_REQUEST_MERGED", work, "merged", counted("merged", reviewed)),
                new ActivityWord("PULL_REQUEST_CLOSED", work, "closed", counted("closed", reviewed)),
                new ActivityWord("REVIEW_APPROVED", work, "approved", new Words("approval", "approvals")),
                new ActivityWord(
                        "REVIEW_CHANGES_REQUESTED",
                        work,
                        "requested changes",
                        new Words("request for changes", "requests for changes")),
                new ActivityWord("REVIEW_COMMENTED", work, "reviewed", new Words("review", "reviews")),
                new ActivityWord("COMMENTED", Set.of(work, issue), "commented", new Words("comment", "comments")),
                new ActivityWord(
                        "CODE_COMMENTED", work, "commented on the code", new Words("code comment", "code comments")),
                new ActivityWord("ISSUE_OPENED", issue, "opened", new Words("opened issue", "opened issues")),
                new ActivityWord("ISSUE_CLOSED", issue, "closed", new Words("closed issue", "closed issues")));
    }

    private static Words counted(String outcome, Words work) {
        return new Words(outcome + " " + work.one(), outcome + " " + work.many());
    }

    record TeamPage(String kind, String path, String address, String members) {}

    record RootPage(String kind, String referenceKind, ItemDescriptor.Words noun, String members) {}

    RootPage rootPage(String path);

    TeamPage teamPage(String root, String slug, boolean sameNativeId, boolean child);

    default boolean rootIsTeam() {
        return false;
    }

    default boolean inheritedRoleIsHigher(String inherited, String direct) {
        return false;
    }

    boolean isReviewAnchor(String fragment);

    String reviewPrefix();

    default Optional<Integer> reviewNumber(String ref) {
        String prefix = reviewPrefix() + "/";
        if (!ref.startsWith(prefix)) return Optional.empty();
        String number = ref.substring(prefix.length());
        return number.matches("[1-9][0-9]{0,8}") ? Optional.of(Integer.parseInt(number)) : Optional.empty();
    }
}
