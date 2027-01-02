package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StateUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.StateUse.WaitsFor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CountedActivity;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Native addresses and references for a repository source. The connection selects the grammar. */
public interface ScmManifest extends IntegrationManifest {
    static Optional<ScmManifest> find(IntegrationManifestRegistry manifests, IntegrationKind kind) {
        return manifests.manifestFor(kind).filter(ScmManifest.class::isInstance).map(ScmManifest.class::cast);
    }

    String nativeNumber(ItemKind kind, int number);

    default String subject(String path, ItemKind kind, int number) {
        return path + nativeNumber(kind, number);
    }

    default Words teamName() {
        return new Words("team", "teams");
    }

    /** The codes mean the same in both tools. Only the word for failed checks is the tool's own. */
    static List<StateUse> changeStates(String failed) {
        return List.of(
                StateUse.open("draft", "Draft", null),
                StateUse.open("changes", "Changes requested", WaitsFor.AUTHOR),
                StateUse.open("failed", failed, WaitsFor.AUTHOR),
                StateUse.open("review", "Review requested", WaitsFor.REVIEWER),
                StateUse.open("merge", "Ready to merge", WaitsFor.AUTHOR),
                StateUse.open("open", "Open", null),
                StateUse.finished("merged", "Merged"),
                StateUse.finished("closed", "Closed"));
    }

    static List<StateUse> issueStates() {
        return List.of(
                StateUse.open("no_reply", "No reply yet", WaitsFor.ASSIGNEE),
                StateUse.open("open", "Open", null),
                StateUse.finished("closed", "Closed"));
    }

    /** The tools share the codes. Three answers of one review count together, and a second review does not count again. */
    static List<CountedActivity> countedActivities(ItemKind work, ItemKind issue) {
        return List.of(
                new CountedActivity("PULL_REQUEST_OPENED", work),
                new CountedActivity("PULL_REQUEST_MERGED", work),
                new CountedActivity("PULL_REQUEST_CLOSED", work),
                new CountedActivity("REVIEW_APPROVED", work, "REVIEWED"),
                new CountedActivity("REVIEW_CHANGES_REQUESTED", work, "REVIEWED"),
                new CountedActivity("REVIEW_COMMENTED", work, "REVIEWED"),
                new CountedActivity("COMMENTED", work),
                new CountedActivity("COMMENTED", issue),
                new CountedActivity("CODE_COMMENTED", work),
                new CountedActivity("ISSUE_OPENED", issue),
                new CountedActivity("ISSUE_CLOSED", issue));
    }

    /** The codes of the {@link PlaceKind} of a team and of a repository. */
    record PlaceCodes(String team, String repository) {}

    PlaceCodes placeCodes();

    Addresses addresses();

    record Addresses(
            String repositorySuffix,
            String reviewPrefix,
            Pattern commentAnchor,
            Function<Page, Optional<WorkAddress>> workAddress) {
        public boolean isCommentAnchor(String anchor) {
            return commentAnchor.matcher(anchor).matches();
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
