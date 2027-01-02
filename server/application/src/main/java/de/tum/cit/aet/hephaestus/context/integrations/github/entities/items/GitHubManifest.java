package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_DISCUSSION;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_ISSUE;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PROJECT;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_PULL_REQUEST;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind.GITHUB_REPOSITORY;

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
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning;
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

@Component
public class GitHubManifest implements ScmManifest, SourceOperationManifest {
    private static final Map<EventType, EventUse> PULL_REQUEST_EVENTS = Map.ofEntries(
            Map.entry(EventType.OPENED, EventUse.once("Opened")),
            Map.entry(EventType.READY_FOR_REVIEW, EventUse.once("Marked ready for review")),
            Map.entry(EventType.NEW_VERSION, EventUse.once("New commits pushed")),
            Map.entry(EventType.CI_COMPLETED, EventUse.repeats("Checks finished")),
            Map.entry(EventType.UNKNOWN_CHANGE, EventUse.once("Version changed, fields unknown")),
            Map.entry(EventType.EDITED, EventUse.once("Title or description edited")),
            Map.entry(EventType.REVIEW_REQUESTED, EventUse.repeats("Review requested")),
            Map.entry(EventType.REQUEST_REMOVED, EventUse.repeats("Review request removed")),
            Map.entry(EventType.REVIEW_SUBMITTED, EventUse.repeats("Review submitted")),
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
    private static final Declared FILE = new Declared(
            "One file at the head commit, by its path. Search the files to find one.",
            Set.of(Location.Form.LINES, Location.Form.TEXT),
            false,
            false);
    private static final Declared CHANGED_FILE = new Declared(
            "One changed file with its patch from base to head, by its path. An empty search lists the changed files.",
            Set.of(Location.Form.LINES, Location.Form.TEXT),
            false,
            false);
    static final Map<String, Kind> KINDS = Map.of(
            GITHUB_DISCUSSION,
                    new Kind(
                            "discussion",
                            new Words("discussion", "discussions"),
                            new Help(
                                    "Read the opening post, then the replies and the chosen answer.",
                                    "Find a discussion by title, URL, number or words in the thread."),
                            Map.of(
                                    PartType.TEXT,
                                            Declared.text("Opening post").own().written(),
                                    PartType.COMMENT,
                                            Declared.text("Comments and their replies")
                                                    .own()
                                                    .written()),
                            Map.of(
                                    "contained_in",
                                    "The repository of this discussion",
                                    "mentions",
                                    "Work linked in the discussion"),
                            Map.of(),
                            Set.of(Person.AUTHOR, Person.ANSWER_CHOSEN_BY),
                            List.of()),
            GITHUB_PROJECT,
                    new Kind(
                            "project",
                            new Words("project", "projects"),
                            new Help(
                                    "Check the plan and its status updates. Open each member separately.",
                                    "Find a public organization Project by name, number or words in the plan.",
                                    List.of("Project views", "Membership values")),
                            Map.of(
                                    PartType.TEXT,
                                            Declared.text("Description and readme")
                                                    .own()
                                                    .written(),
                                    GitHubPlanning.STATUS,
                                            Declared.text("Status updates and dates")
                                                    .own()
                                                    .written(),
                                    GitHubPlanning.VIEW,
                                            Declared.text(
                                                            "Open a linked Project view by number to read its layout and filter")
                                                    .own()),
                            Map.of(
                                    "planned_in",
                                    "Issues and pull requests in this Project",
                                    "mentions",
                                    "Work linked in the plan"),
                            Map.of(),
                            Set.of(Person.AUTHOR),
                            List.of()),
            GITHUB_PULL_REQUEST,
                    new Kind(
                            "pull_request",
                            new Words("pull request", "pull requests"),
                            new Help(
                                    "Open the pull request for its title and state, its text, or search the changed files.",
                                    "Search by title, repository or #number.",
                                    List.of("Comments", "Reviews", "Commits", "Files", "Checks")),
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description").own(),
                                    PartType.CHANGED_FILE,
                                    CHANGED_FILE,
                                    PartType.COMMIT,
                                    Declared.text(
                                            "One commit from base to head, by its SHA. Its field patch has the lines that it changed. Name the field to read it"),
                                    PartType.FILE,
                                    FILE,
                                    PartType.CI_JOB,
                                    Declared.text(
                                                    "One check run or status of the head commit. The answer for all of them has the merge decision")
                                            .own(),
                                    PartType.REVIEW,
                                    Declared.text("One submitted review with its decision, in submission order")
                                            .own()
                                            .written(),
                                    PartType.COMMENT,
                                    Declared.text("One comment. Its key starts with issue: or review:")
                                            .own()
                                            .written(),
                                    PartType.THREAD,
                                    new Declared(
                                            "One thread of comments on a file of the change, with its state and who opened it. Its comments name its key",
                                            Set.of(),
                                            true,
                                            true)),
                            Map.of(
                                    "contained_in",
                                    "The repository of this pull request",
                                    "closes",
                                    "Issues this pull request closes",
                                    "mentions",
                                    "Follow references in the title and description",
                                    "planned_in",
                                    "Projects that include this work"),
                            PULL_REQUEST_EVENTS,
                            Set.of(EventType.REOPENED, EventType.COMMENT_ADDED, EventType.COMMENT_EDITED),
                            CHANGE_ROLES,
                            ScmManifest.changeStates("Checks failed")),
            GITHUB_ISSUE,
                    new Kind(
                            "issue",
                            new Words("issue", "issues"),
                            new Help(
                                    "Open the issue or follow its closing pull requests.",
                                    "Search by title, repository or #number.",
                                    List.of("Comments")),
                            Map.of(
                                    PartType.TEXT,
                                    Declared.text("The description"),
                                    PartType.COMMENT,
                                    Declared.text("One issue comment").own().written()),
                            Map.of(
                                    "contained_in",
                                    "The repository of this issue",
                                    "closes",
                                    "Pull requests that close this issue",
                                    "parent",
                                    "Parent issue or child issues",
                                    "blocks",
                                    "Issues this issue blocks or depends on",
                                    "related",
                                    "Related issues",
                                    "duplicate",
                                    "Original issue or its duplicates",
                                    "mentions",
                                    "Follow references in the title and description",
                                    "planned_in",
                                    "Projects that include this work"),
                            ISSUE_EVENTS,
                            Set.of(EventType.COMMENT_ADDED, EventType.COMMENT_EDITED),
                            ISSUE_ROLES,
                            ScmManifest.issueStates()),
            // The repository has fields and no part. Its files are parts of a pull request.
            GITHUB_REPOSITORY,
                    new Kind(
                            "repository",
                            new Words("repository", "repositories"),
                            new Help(
                                    "Open the repository for its name and for facts about its recent issues, pull requests and merges. A fact that is absent is not known.",
                                    "A repository is not searched."),
                            Map.of(),
                            Map.of()));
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
        if (!"GITHUB".equals(kind.sourceTool()) || !ScmItemEvents.ALL.contains(kind)) return Optional.empty();
        return operations.get();
    }

    private static final Pattern COMMIT_SHA = Pattern.compile("[0-9a-f]{7,64}");
    private static final Set<String> TABS = Set.of("files", "changes", "commits", "checks");

    private static final Addresses ADDRESSES = new Addresses(
            "/",
            "pull",
            Pattern.compile("(issuecomment-|discussion_r|pullrequestreview-)[1-9][0-9]*"),
            GitHubManifest::workAddress);

    @Override
    public Addresses addresses() {
        return ADDRESSES;
    }

    @Override
    public PlaceCodes placeCodes() {
        return new PlaceCodes("TEAM", "REPOSITORY");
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
    public static Optional<WorkAddress> workAddress(Page page) {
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
                        new Words("organization", "organizations"),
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
                        "REPOSITORY",
                        new Words("repository", "repositories"),
                        Set.of("ORGANIZATION"),
                        List.of(
                                new PlaceKind.Role("READ", "Read"),
                                new PlaceKind.Role("TRIAGE", "Triage"),
                                new PlaceKind.Role("TRIAGE_PLUS", "Triage plus"),
                                new PlaceKind.Role("MODERATE", "Moderate"),
                                new PlaceKind.Role("WRITE", "Write"),
                                new PlaceKind.Role("MAINTAIN", "Maintain"),
                                new PlaceKind.Role("ADMIN", "Admin"))));
    }

    @Override
    public Map<String, Kind> kinds() {
        return KINDS;
    }

    @Override
    public List<ItemKind> listed() {
        return List.of(ScmItemEvents.PULL_REQUEST, ScmItemEvents.ISSUE, ScmItemEvents.REPOSITORY);
    }

    @Override
    public List<ActivityWord> activityWords() {
        return ScmManifest.activityWords(
                ScmItemEvents.PULL_REQUEST, ScmItemEvents.ISSUE, new Words("pull request", "pull requests"));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(ScmItemEvents.PULL_REQUEST, ScmItemEvents.ISSUE, ScmItemEvents.REPOSITORY),
                Map.of(ScmItemEvents.PULL_REQUEST, Set.of(CopyCapability.SUMMARY, CopyCapability.LINE_NOTE)));
    }
}
