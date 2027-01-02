package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_MERGE_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_PROJECT;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITLAB_WORK_ITEM;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventUse;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Person;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls.Page;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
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
    private static final Map<EventType, EventUse> MERGE_REQUEST_EVENTS = Map.ofEntries(
            Map.entry(EventType.OPENED, EventUse.once("Opened")),
            Map.entry(EventType.READY_FOR_REVIEW, EventUse.once("Marked ready for review")),
            Map.entry(EventType.NEW_VERSION, EventUse.once("New commits pushed")),
            Map.entry(EventType.UNKNOWN_CHANGE, EventUse.once("Version changed, fields unknown")),
            Map.entry(EventType.EDITED, EventUse.once("Title or description edited")),
            Map.entry(EventType.REVIEW_REQUESTED, EventUse.repeats("Review requested")),
            Map.entry(EventType.REQUEST_REMOVED, EventUse.repeats("Review request removed")),
            Map.entry(EventType.MERGED, EventUse.once("Merged")),
            Map.entry(EventType.CLOSED, EventUse.once("Closed without merging")));
    private static final Map<EventType, EventUse> ISSUE_EVENTS = Map.of(
            EventType.OPENED, EventUse.once("Opened"),
            EventType.NEW_VERSION, EventUse.once("Details changed"),
            EventType.CLOSED, EventUse.once("Closed"),
            EventType.REMOVED, EventUse.once("Deleted"));
    private static final Set<String> CHANGE_ROLES = Set.of(
            Person.AUTHOR,
            Person.ASSIGNEE,
            Person.REQUESTED_REVIEWER,
            Person.REVIEWER,
            Person.APPROVER,
            Person.MERGED_BY,
            Person.CLOSED_BY);
    private static final Set<String> ISSUE_ROLES = Set.of(Person.AUTHOR, Person.ASSIGNEE, Person.CLOSED_BY);

    /** A thread has fields and no words. The words are in its notes. */
    private static final Declared THREAD = new Declared(
            "One thread of notes, with its state if it can be resolved and who opened it. Its notes name its key",
            Set.of(),
            true,
            true);

    static final Map<String, Kind> KINDS = Map.of(
            GITLAB_MERGE_REQUEST,
                    new Kind(
                            "pull_request",
                            new Words("merge request", "merge requests"),
                            new Help(
                                    "Open the merge request for its title and state, its text, or search the changed files.",
                                    "Search by title, project or !number.",
                                    List.of("Comments", "Reviews", "Commits", "Files")),
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description").own(),
                                    PartType.CHANGED_FILE,
                                    new Declared(
                                            "One changed file with its patch from base to head, by its path. An empty search lists the changed files.",
                                            Set.of(Location.Form.LINES, Location.Form.TEXT),
                                            false,
                                            false),
                                    PartType.COMMIT,
                                    Declared.text(
                                            "One commit from base to head, by its SHA. Its field patch has the lines that it changed. Name the field to read it"),
                                    PartType.FILE,
                                    new Declared(
                                            "One file at the head commit, by its path. Search the files to find one.",
                                            Set.of(Location.Form.LINES, Location.Form.TEXT),
                                            false,
                                            false),
                                    PartType.REVIEW,
                                    new Declared(
                                            "One review decision of a person, in submission order",
                                            Set.of(),
                                            true,
                                            true),
                                    PartType.COMMENT,
                                    Declared.text("One note of a discussion")
                                            .own()
                                            .written(),
                                    PartType.THREAD,
                                    THREAD,
                                    PartType.CI_JOB,
                                    Declared.text(
                                                    "One job of the head pipeline with its failed tests. The answer for all of them has the tested commit and the state of the pipeline")
                                            .own()),
                            Map.of(
                                    "contained_in",
                                    "The project of this merge request",
                                    "closes",
                                    "Issues this merge request closes",
                                    "mentions",
                                    "Follow references in the title and description"),
                            MERGE_REQUEST_EVENTS,
                            Set.of(EventType.REOPENED, EventType.COMMENT_ADDED, EventType.COMMENT_EDITED),
                            CHANGE_ROLES,
                            ScmManifest.changeStates("Pipeline failed")),
            GITLAB_WORK_ITEM,
                    new Kind(
                            "issue",
                            new Words("issue", "issues"),
                            new Help(
                                    "Open the issue or follow its closing merge requests.",
                                    "Search by title, project or #number.",
                                    List.of("Comments")),
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description"),
                                    PartType.COMMENT,
                                    Declared.text("One note of the issue").own().written(),
                                    PartType.THREAD,
                                    THREAD),
                            Map.of(
                                    "contained_in",
                                    "The project of this issue",
                                    "closes",
                                    "Merge requests that close this issue",
                                    "parent",
                                    "Parent issue or child issues",
                                    "blocks",
                                    "Issues this issue blocks or depends on",
                                    "related",
                                    "Related issues",
                                    "mentions",
                                    "Follow references in the title and description"),
                            ISSUE_EVENTS,
                            Set.of(EventType.COMMENT_ADDED, EventType.COMMENT_EDITED),
                            ISSUE_ROLES,
                            ScmManifest.issueStates()),
            // The project has fields and no part. Its files are parts of a merge request.
            GITLAB_PROJECT,
                    new Kind(
                            "repository",
                            new Words("project", "projects"),
                            new Help(
                                    "Open the project for its path and for facts about its recent merge requests and merges. A fact that is absent is not known.",
                                    "A project is not searched."),
                            Map.of(),
                            Map.of()));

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
    public Words teamName() {
        return new Words("group", "groups");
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
            new Addresses("/-/", "merge-request", Pattern.compile("note_[1-9][0-9]*"), GitLabManifest::workAddress);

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
                new PlaceKind("SUBGROUP", new Words("subgroup", "subgroups"), Set.of("GROUP", "SUBGROUP"), ROLES),
                new PlaceKind("PROJECT", new Words("project", "projects"), Set.of("GROUP", "SUBGROUP"), ROLES));
    }

    @Override
    public Map<String, Kind> kinds() {
        return KINDS;
    }

    @Override
    public List<ItemKind> listed() {
        return List.of(ScmItemEvents.MERGE_REQUEST, ScmItemEvents.WORK_ITEM, ScmItemEvents.PROJECT);
    }

    @Override
    public List<ActivityWord> activityWords() {
        return ScmManifest.activityWords(
                ScmItemEvents.MERGE_REQUEST, ScmItemEvents.WORK_ITEM, new Words("merge request", "merge requests"));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(ScmItemEvents.MERGE_REQUEST, ScmItemEvents.WORK_ITEM, ScmItemEvents.PROJECT),
                Map.of(ScmItemEvents.MERGE_REQUEST, Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
