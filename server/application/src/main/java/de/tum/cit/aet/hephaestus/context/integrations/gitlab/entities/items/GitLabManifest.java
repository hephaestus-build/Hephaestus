package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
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
        if (!kind.equals(ScmItemEvents.WORK_ITEM) && !kind.equals(ScmItemEvents.MERGE_REQUEST)) return Optional.empty();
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

    private static final Addresses ADDRESSES = new Addresses(
            "/-/",
            "merge-request",
            Pattern.compile("note_[1-9][0-9]*"),
            Pattern.compile("discussion"),
            GitLabManifest::workAddress);

    @Override
    public Addresses addresses() {
        return ADDRESSES;
    }

    @Override
    public PlaceCodes placeCodes() {
        return new PlaceCodes("SUBGROUP", "PROJECT");
    }

    @Override
    public String nativeNumber(ItemKind kind, int number) {
        return (kind.equals(ScmItemEvents.WORK_ITEM) ? "#" : "!") + number;
    }

    /**
     * {@code /namespace/[subgroups/]project/-/merge_requests|issues|work_items/N}. Split on the route
     * marker, not on fixed positions, so nested groups work. A project work item names an issue only if
     * one is mirrored under that number, which the caller's issue lookup decides; a group-level work item
     * or epic has no project and is unsupported rather than guessed at.
     */
    public static Optional<WorkAddress> workAddress(Page page) {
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
                        ? Optional.of(new WorkAddress(repositoryName, ScmItemEvents.MERGE_REQUEST, number.get()))
                        : Optional.empty();
            case "issues", "work_items" ->
                tail.isEmpty()
                        ? Optional.of(new WorkAddress(repositoryName, ScmItemEvents.WORK_ITEM, number.get()))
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
                new PlaceKind(
                        "PROJECT",
                        new ItemDescriptor.Words("project", "projects"),
                        Set.of("GROUP", "SUBGROUP"),
                        ROLES));
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(
                new WorkType(
                        "merge_request", ScmItemEvents.MERGE_REQUEST, ScmManifest.changeStatuses("Pipeline failed")),
                ScmManifest.issues(ScmItemEvents.WORK_ITEM),
                new WorkType("project", ScmItemEvents.PROJECT));
    }

    @Override
    public List<ActivityWord> activityWords() {
        return ScmManifest.activityWords(
                ScmItemEvents.MERGE_REQUEST,
                ScmItemEvents.WORK_ITEM,
                new ItemDescriptor.Words("merge request", "merge requests"));
    }

    @Override
    public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
        if (descriptor.kind().equals(ScmItemEvents.MERGE_REQUEST))
            return new ItemDescriptor.Words("merge request", "merge requests");
        if (descriptor.kind().equals(ScmItemEvents.PROJECT)) return new ItemDescriptor.Words("project", "projects");
        return ScmManifest.super.nameFor(descriptor);
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(ScmItemEvents.MERGE_REQUEST, ScmItemEvents.WORK_ITEM, ScmItemEvents.PROJECT),
                Set.of(
                        ScmItemEvents.MERGE_REQUEST_OPENED,
                        ScmItemEvents.MERGE_REQUEST_READY,
                        ScmItemEvents.MERGE_REQUEST_SYNCHRONIZED,
                        ScmItemEvents.MERGE_REQUEST_CHANGED,
                        ScmItemEvents.MERGE_REQUEST_EDITED,
                        ScmItemEvents.MERGE_REQUEST_LINKED_ISSUE_UPDATED,
                        ScmItemEvents.MERGE_REQUEST_MERGED,
                        ScmItemEvents.MERGE_REQUEST_CLOSED,
                        ScmItemEvents.WORK_ITEM_OPENED,
                        ScmItemEvents.WORK_ITEM_UPDATED,
                        ScmItemEvents.WORK_ITEM_CLOSED),
                Map.of(ScmItemEvents.MERGE_REQUEST, Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
