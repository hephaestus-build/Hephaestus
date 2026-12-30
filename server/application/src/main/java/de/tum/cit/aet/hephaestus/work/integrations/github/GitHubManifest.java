package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for GitHub. */
@Component
public class GitHubManifest implements ScmManifest, SourceOperationManifest {
    private Supplier<Optional<Reader>> operations = Optional::empty;

    // Jobs have no reader. On the server, GitHubSourceReader needs ScmItemService, whose ScmItemAccess
    // needs the IntegrationManifestRegistry that includes this manifest.
    @Autowired
    void configureReads(ObjectProvider<GitHubSourceReader> readers) {
        operations = () -> Optional.ofNullable(readers.getIfAvailable());
    }

    @Override
    public boolean repositoryGrantCoversAllFeatures() {
        return true;
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        if (!ScmItemEvents.ALL.contains(kind) || kind.equals(ScmItemEvents.FILE)) return Optional.empty();
        return operations.get();
    }

    private static final Pattern COMMIT_SHA = Pattern.compile("[0-9a-f]{7,64}");
    private static final Set<String> TABS = Set.of("files", "changes", "commits", "checks");

    private static final Addresses ADDRESSES = new Addresses(
            "/",
            "pull",
            Pattern.compile("(issuecomment-|discussion_r|pullrequestreview-)[1-9][0-9]*"),
            Pattern.compile("pullrequestreview-[1-9][0-9]{0,18}"));

    @Override
    public Addresses addresses() {
        return ADDRESSES;
    }

    @Override
    public String rootPlace(String path) {
        return "ORGANIZATION";
    }

    @Override
    public PlaceCodes placeCodes() {
        return new PlaceCodes("TEAM", "REPOSITORY");
    }

    @Override
    public RootPage rootPage(String path) {
        return new RootPage(
                "GITHUB_ORGANIZATION",
                "scm.organization",
                new ItemDescriptor.Words("organization", "organizations"),
                "orgs/" + path + "/people");
    }

    @Override
    public TeamPage teamPage(String root, String slug, boolean sameNativeId, boolean child) {
        var address = "orgs/" + root + "/teams/" + slug;
        return new TeamPage(
                child ? "GITHUB_CHILD_TEAM" : "GITHUB_TEAM", root + "/" + slug, address, address + "/members");
    }

    @Override
    public String nativeNumber(ItemKind kind, int number) {
        return "#" + number;
    }

    /** Issues and pull requests share a number sequence. The path distinguishes the issue. */
    @Override
    public String subject(String path, ItemKind kind, int number) {
        return kind.equals(ScmItemEvents.ISSUE)
                ? path + "/issues/" + number
                : ScmManifest.super.subject(path, kind, number);
    }

    /**
     * {@code /owner/repo/pull/N[/tab]} or {@code /owner/repo/issues/N}. A repository is exactly two
     * segments on GitHub.
     */
    @Override
    public Optional<WorkAddress> workAddress(Page page) {
        List<String> segments = page.segments();
        if (segments.size() < 4) {
            return Optional.empty();
        }
        Optional<Integer> number = ReviewedWorkUrls.number(segments.get(3));
        if (number.isEmpty()) {
            return Optional.empty();
        }
        String repositoryName = segments.get(0) + "/" + segments.get(1);
        List<String> tail = segments.subList(4, segments.size());
        return switch (segments.get(2)) {
            case "pull" ->
                isGitHubPullRequestTail(tail)
                        ? Optional.of(new WorkAddress(repositoryName, ScmItemEvents.PULL_REQUEST, number.get()))
                        : Optional.empty();
            case "issues" ->
                tail.isEmpty()
                        ? Optional.of(new WorkAddress(repositoryName, ScmItemEvents.ISSUE, number.get()))
                        : Optional.empty();
            default -> Optional.empty();
        };
    }

    private static boolean isGitHubPullRequestTail(List<String> tail) {
        return tail.isEmpty()
                || (tail.size() == 1 && TABS.contains(tail.get(0)))
                || (tail.size() == 2
                        && tail.get(0).equals("commits")
                        && COMMIT_SHA.matcher(tail.get(1)).matches());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public String reviewCommitFor(@Nullable String recordedCommit, @Nullable String currentHead) {
        if (recordedCommit == null || recordedCommit.isBlank() || currentHead == null || currentHead.isBlank()) {
            return "UNKNOWN";
        }
        return recordedCommit.equals(currentHead) ? "CURRENT_HEAD" : "OTHER_COMMIT";
    }

    @Override
    public List<PlaceKind> placeKinds() {
        return List.of(
                new PlaceKind(
                        "ORGANIZATION",
                        new ItemDescriptor.Words("organization", "organizations"),
                        Set.of(),
                        List.of(new PlaceKind.Role("ADMIN", "Owner"), new PlaceKind.Role("MEMBER", "Member"))),
                new PlaceKind(
                        "TEAM",
                        teamName(),
                        Set.of("ORGANIZATION", "TEAM"),
                        List.of(
                                new PlaceKind.Role("MAINTAINER", "Maintainer"),
                                new PlaceKind.Role("MEMBER", "Member"))),
                new PlaceKind(
                        "REPOSITORY", new ItemDescriptor.Words("repository", "repositories"), Set.of("ORGANIZATION")));
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(
                new WorkType("pull_request", ScmItemEvents.PULL_REQUEST, ScmManifest.changeStatuses("Checks failed")),
                ScmManifest.issues(),
                new WorkType("pull_request_review", ScmItemEvents.PULL_REQUEST_REVIEW),
                new WorkType("repository", ScmItemEvents.REPOSITORY),
                new WorkType("file", ScmItemEvents.FILE));
    }

    @Override
    public List<ActivityWord> activityWords() {
        return ScmManifest.activityWords(new ItemDescriptor.Words("pull request", "pull requests"));
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(
                        Capability.WEBHOOK_INGEST,
                        Capability.TOKEN_REFRESH,
                        Capability.FEEDBACK_DELIVERY,
                        Capability.INLINE_FEEDBACK),
                Map.of(Capability.MESSAGING, "Hephaestus answers in comments and sends no other messages on GitHub."));
    }

    @Override
    public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST))
            return new ItemDescriptor.Words("pull request", "pull requests");
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
            return new ItemDescriptor.Words("pull request review", "pull request reviews");
        return ScmManifest.super.nameFor(descriptor);
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(
                        ScmItemEvents.PULL_REQUEST,
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        ScmItemEvents.ISSUE,
                        ScmItemEvents.REPOSITORY,
                        ScmItemEvents.FILE),
                Map.ofEntries(
                        Map.entry(ScmItemEvents.PULL_REQUEST_OPENED, Set.of("repository.pull_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_READY, Set.of("repository.pull_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED, Set.of("repository.pull_request")),
                        Map.entry(
                                ScmItemEvents.PULL_REQUEST_CHECKS_COMPLETED,
                                Set.of("repository.check_suite", "repository.status")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_EDITED, Set.of("repository.pull_request")),
                        Map.entry(
                                ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED,
                                Set.of("repository.issues", "repository.pull_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_MERGED, Set.of("repository.pull_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_CLOSED, Set.of("repository.pull_request")),
                        Map.entry(ScmItemEvents.ISSUE_OPENED, Set.of("repository.issues")),
                        Map.entry(ScmItemEvents.ISSUE_UPDATED, Set.of("repository.issues")),
                        Map.entry(ScmItemEvents.ISSUE_CLOSED, Set.of("repository.issues")),
                        Map.entry(
                                ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED, Set.of("repository.pull_request_review"))),
                Map.of(
                        ScmItemEvents.PULL_REQUEST,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE),
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
