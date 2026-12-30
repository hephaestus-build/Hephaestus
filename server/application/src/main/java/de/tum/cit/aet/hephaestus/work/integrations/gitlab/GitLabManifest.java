package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * What the GitLab adapter can do. GitLab is opt-in, but its manifest stays registered either way, so that a workspace
 * can be told that connecting GitLab would wake a dormant practice.
 */
@Component
public class GitLabManifest implements ScmManifest, SourceOperationManifest {
    private Supplier<Optional<Reader>> operations = Optional::empty;

    @Autowired
    void configureReads(ObjectProvider<GitLabSourceReader> readers) {
        operations = () -> Optional.ofNullable(readers.getIfAvailable());
    }

    @Override
    public boolean publishesStandaloneComments() {
        return true;
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        if (!kind.equals(ScmItemEvents.ISSUE) && !kind.equals(ScmItemEvents.PULL_REQUEST)) return Optional.empty();
        return operations.get();
    }

    /** The levels of {@code AccessLevelEnum}, without the one for no access. */
    private static final List<PlaceKind.Role> ROLES = List.of(
            new PlaceKind.Role("ADMIN", "Admin"),
            new PlaceKind.Role("OWNER", "Owner"),
            new PlaceKind.Role("MAINTAINER", "Maintainer"),
            new PlaceKind.Role("DEVELOPER", "Developer"),
            new PlaceKind.Role("REPORTER", "Reporter"),
            new PlaceKind.Role("PLANNER", "Planner"),
            new PlaceKind.Role("GUEST", "Guest"),
            new PlaceKind.Role("MINIMAL_ACCESS", "Minimal access"));

    private static final Set<String> TABS = Set.of("diffs", "commits", "pipelines", "reports");

    @Override
    public ItemDescriptor.Words teamName() {
        return new ItemDescriptor.Words("group", "groups");
    }

    @Override
    public boolean supportsPipelines() {
        return true;
    }

    @Override
    public boolean keepsReviewersListed() {
        return true;
    }

    private static final Addresses ADDRESSES =
            new Addresses("/-/", "merge-request", Pattern.compile("note_[1-9][0-9]*"), Pattern.compile("discussion"));

    @Override
    public Addresses addresses() {
        return ADDRESSES;
    }

    @Override
    public boolean rootIsTeam() {
        return true;
    }

    private static final List<String> GROUP_ROLES =
            List.of("GUEST", "PLANNER", "REPORTER", "DEVELOPER", "MAINTAINER", "OWNER", "ADMIN");

    @Override
    public boolean inheritedRoleIsHigher(String inherited, String direct) {
        int level = GROUP_ROLES.indexOf(direct);
        return level >= 0 && GROUP_ROLES.indexOf(inherited) > level;
    }

    @Override
    public String rootPlace(String path) {
        return path.contains("/") ? "SUBGROUP" : "GROUP";
    }

    @Override
    public PlaceCodes placeCodes() {
        return new PlaceCodes("SUBGROUP", "PROJECT");
    }

    @Override
    public RootPage rootPage(String path) {
        return new RootPage(groupKind(path), "scm.group", teamName(), members(path));
    }

    @Override
    public TeamPage teamPage(String root, String slug, boolean sameNativeId, boolean child) {
        String path = sameNativeId ? root : root + "/" + slug;
        return new TeamPage(groupKind(path), path, path, members(path));
    }

    private static String groupKind(String path) {
        return path.contains("/") ? "GITLAB_SUBGROUP" : "GITLAB_GROUP";
    }

    private static String members(String path) {
        return "groups/" + path + "/-/group_members";
    }

    @Override
    public String nativeNumber(ItemKind kind, int number) {
        return (kind.equals(ScmItemEvents.ISSUE) ? "#" : "!") + number;
    }

    /**
     * {@code /namespace/[subgroups/]project/-/merge_requests|issues|work_items/N}. Split on the route
     * marker, not on fixed positions, so nested groups work. A project work item names an issue only if
     * one is mirrored under that number, which the caller's issue lookup decides; a group-level work item
     * or epic has no project and is unsupported rather than guessed at.
     */
    @Override
    public Optional<WorkAddress> workAddress(Page page) {
        List<String> segments = page.segments();
        int marker = segments.indexOf("-");
        if (marker < 2 || segments.get(0).equals("groups") || segments.size() < marker + 3) {
            return Optional.empty();
        }
        Optional<Integer> number = ReviewedWorkUrls.number(segments.get(marker + 2));
        if (number.isEmpty()) {
            return Optional.empty();
        }
        String repositoryName = String.join("/", segments.subList(0, marker));
        List<String> tail = segments.subList(marker + 3, segments.size());
        return switch (segments.get(marker + 1)) {
            case "merge_requests" ->
                tail.isEmpty() || (tail.size() == 1 && TABS.contains(tail.get(0)))
                        ? Optional.of(new WorkAddress(repositoryName, ScmItemEvents.PULL_REQUEST, number.get()))
                        : Optional.empty();
            case "issues", "work_items" ->
                tail.isEmpty()
                        ? Optional.of(new WorkAddress(repositoryName, ScmItemEvents.ISSUE, number.get()))
                        : Optional.empty();
            default -> Optional.empty();
        };
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<PlaceKind> placeKinds() {
        return List.of(
                new PlaceKind("GROUP", teamName(), Set.of(), ROLES),
                new PlaceKind(
                        "SUBGROUP",
                        new ItemDescriptor.Words("subgroup", "subgroups"),
                        Set.of("GROUP", "SUBGROUP"),
                        ROLES),
                new PlaceKind("PROJECT", new ItemDescriptor.Words("project", "projects"), Set.of("GROUP", "SUBGROUP")));
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(
                new WorkType(
                        "merge_request", ScmItemEvents.PULL_REQUEST, ScmManifest.changeStatuses("Pipeline failed")),
                ScmManifest.issues(),
                new WorkType("merge_request_review", ScmItemEvents.PULL_REQUEST_REVIEW),
                new WorkType("project", ScmItemEvents.REPOSITORY),
                new WorkType("file", ScmItemEvents.FILE));
    }

    @Override
    public List<ActivityWord> activityWords() {
        return ScmManifest.activityWords(new ItemDescriptor.Words("merge request", "merge requests"));
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(
                        Capability.WEBHOOK_INGEST,
                        Capability.TOKEN_REFRESH,
                        Capability.FEEDBACK_DELIVERY,
                        Capability.INLINE_FEEDBACK),
                Map.of(Capability.MESSAGING, "Hephaestus answers in comments and sends no other messages on GitLab."));
    }

    @Override
    public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST))
            return new ItemDescriptor.Words("merge request", "merge requests");
        if (descriptor.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
            return new ItemDescriptor.Words("merge request review", "merge request reviews");
        if (descriptor.kind().equals(ScmItemEvents.REPOSITORY)) return new ItemDescriptor.Words("project", "projects");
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
                        Map.entry(ScmItemEvents.PULL_REQUEST_OPENED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_READY, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_SYNCHRONIZED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_EDITED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED, Set.of("issue", "merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_MERGED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.PULL_REQUEST_CLOSED, Set.of("merge_request")),
                        Map.entry(ScmItemEvents.ISSUE_OPENED, Set.of("issue")),
                        Map.entry(ScmItemEvents.ISSUE_UPDATED, Set.of("issue")),
                        Map.entry(ScmItemEvents.ISSUE_CLOSED, Set.of("issue")),
                        // Only a comment on a diff line has a version: GitLab does not name the commit of an approval.
                        Map.entry(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED, Set.of("merge_request", "note"))),
                Map.of(
                        ScmItemEvents.PULL_REQUEST,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE),
                        ScmItemEvents.PULL_REQUEST_REVIEW,
                        Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
