package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor.Words;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
import de.tum.cit.aet.hephaestus.work.spi.WorkType.Status;
import de.tum.cit.aet.hephaestus.work.spi.WorkType.WaitsFor;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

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

    /** The codes mean the same in both tools. Only the word for failed checks is the tool's own. */
    static List<Status> changeStatuses(String failed) {
        return List.of(
                Status.open("draft", "Draft", null),
                Status.open("changes", "Changes requested", WaitsFor.AUTHOR),
                Status.open("failed", failed, WaitsFor.AUTHOR),
                Status.open("review", "Review requested", WaitsFor.REVIEWER),
                Status.open("merge", "Ready to merge", WaitsFor.AUTHOR),
                Status.open("open", "Open", null),
                Status.finished("merged", "Merged"),
                Status.finished("closed", "Closed"));
    }

    static WorkType issues() {
        return new WorkType(
                "issue",
                ScmItemEvents.ISSUE,
                List.of(
                        Status.open("no_reply", "No reply yet", WaitsFor.ASSIGNEE),
                        Status.open("open", "Open", null),
                        Status.finished("closed", "Closed")));
    }

    /** The codes are those of {@code ActivityKind}. Only the word for the reviewed work differs between the tools. */
    static List<ActivityWord> activityWords(Words reviewed) {
        var work = ScmItemEvents.PULL_REQUEST;
        var issue = ScmItemEvents.ISSUE;
        return List.of(
                new ActivityWord("PULL_REQUEST_OPENED", work, "opened", counted("opened", reviewed)),
                new ActivityWord("PULL_REQUEST_MERGED", work, "merged", counted("merged", reviewed)),
                new ActivityWord("PULL_REQUEST_CLOSED", work, "closed", counted("closed", reviewed)),
                review("REVIEW_APPROVED", "approved", reviewed),
                review("REVIEW_CHANGES_REQUESTED", "requested changes", reviewed),
                review("REVIEW_COMMENTED", "reviewed", reviewed),
                new ActivityWord("COMMENTED", work, "commented", with(reviewed, "comments")),
                new ActivityWord("COMMENTED", issue, "commented", with(new Words("issue", "issues"), "comments")),
                new ActivityWord("CODE_COMMENTED", work, "commented on the code", with(reviewed, "code comments")),
                new ActivityWord("ISSUE_OPENED", issue, "opened", new Words("opened issue", "opened issues")),
                new ActivityWord("ISSUE_CLOSED", issue, "closed", new Words("closed issue", "closed issues")));
    }

    /** Three answers of one review. A second review of the same work does not count again. */
    private static ActivityWord review(String code, String did, Words work) {
        return new ActivityWord(code, Set.of(ScmItemEvents.PULL_REQUEST), "REVIEWED", did, counted("reviewed", work));
    }

    private static Words counted(String outcome, Words work) {
        return new Words(outcome + " " + work.one(), outcome + " " + work.many());
    }

    private static Words with(Words work, String part) {
        return new Words(work.one() + " with " + part, work.many() + " with " + part);
    }

    record TeamPage(String path, String address) {}

    /** The kind of a reference to the connected organization or group. */
    String rootReferenceKind();

    TeamPage teamPage(String root, String slug);

    /** The code of the {@link PlaceKind} of the connected organization or group. */
    String rootPlace(String path);

    /** The codes of the {@link PlaceKind} of a team and of a repository. */
    record PlaceCodes(String team, String repository) {}

    PlaceCodes placeCodes();

    default boolean rootIsTeam() {
        return false;
    }

    default boolean inheritedRoleIsHigher(String inherited, String direct) {
        return false;
    }

    Addresses addresses();

    record Addresses(String repositorySuffix, String reviewPrefix, Pattern commentAnchor, Pattern reviewAnchor) {
        public boolean isCommentAnchor(String anchor) {
            return commentAnchor.matcher(anchor).matches();
        }

        public boolean isReviewAnchor(String fragment) {
            return reviewAnchor.matcher(fragment).matches();
        }
    }

    /** A repository grant also covers issues, changes and files without separate feature levels. */
    default boolean repositoryGrantCoversAllFeatures() {
        return false;
    }

    /** Inline comments are published on their own, without a submitted review. */
    default boolean publishesStandaloneComments() {
        return false;
    }

    default boolean supportsPipelines() {
        return false;
    }

    default boolean keepsReviewersListed() {
        return false;
    }

    /** Whether a stored native review commit identifies the current work head; unknown without that authority. */
    default String reviewCommitFor(@Nullable String recordedCommit, @Nullable String currentHead) {
        return "UNKNOWN";
    }

    default Optional<Integer> reviewNumber(String ref) {
        String prefix = addresses().reviewPrefix() + "/";
        if (!ref.startsWith(prefix)) return Optional.empty();
        String number = ref.substring(prefix.length());
        return number.matches("[1-9][0-9]{0,8}") ? Optional.of(Integer.parseInt(number)) : Optional.empty();
    }
}
