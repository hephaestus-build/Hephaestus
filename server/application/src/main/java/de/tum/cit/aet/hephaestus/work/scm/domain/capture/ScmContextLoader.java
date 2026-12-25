package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.context.ScmConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer.CheckoutRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoadException;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoader;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckoutException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckouts;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads a repository of the workspace into Hephaestus's context folder, at {@code repos/<host>/<full path>/}: a checkout at
 * the resolved ref, with the Git history that the ref reaches and no credential ({@link RepositoryCheckouts}). The
 * workspace sees a repository only when its connection is active, it monitors the repository, and no team hides it
 * from contributions. Of those, a developer can list, name and load only the ones that {@link RepositoryReadAccess}
 * confirms they may read. Every other repository, of this or another workspace, gets the same refusal.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmContextLoader implements ContextLoader {

    /** How many repositories {@code INDEX.md} lists, and how many open pull requests per repository. */
    static final int LISTED_REPOSITORIES = 40;

    static final int LISTED_PULL_REQUESTS = 10;

    static final String CONFIRMED_ONLY = "Only repositories that this developer is confirmed to read are listed, so the"
            + " workspace can have more.";

    static final String NONE_CONFIRMED = "No repository can be loaded now: access to this workspace's repositories is"
            + " not confirmed for this developer. The workspace does have repositories.";

    private static final Pattern REVIEW_REF = Pattern.compile("(pull|merge-request)/[1-9][0-9]{0,8}");

    private final RepositoryCheckouts checkouts;
    private final ReviewRepositoryPreparer preparer;
    private final WorkspaceTeamRepositorySettingsRepository teamRepositorySettings;
    private final PullRequestRepository pullRequests;
    private final ScmConversationWorkQuery work;
    private final ConversationContextQueryRepository authoredWork;
    private final RepositoryReadAccess access;

    /** Repositories the situation names, and authored pull requests it looks at to rank them. */
    static final int SITUATION_REPOSITORIES = 5;

    static final int SITUATION_AUTHORED = 20;

    /** Open reviews the situation names for one repository, so that a busy one still fits into its line. */
    static final int SITUATION_REVIEWS = 5;

    /**
     * Arguments: the default branch. Run in a loaded review's directory: the merge base, the head's last 5 commits and
     * the changed files against the merge base, at most 40 of them.
     */
    static final String REVIEW_SUMMARY = """
            export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=safe.directory GIT_CONFIG_VALUE_0='*'
            b=$(git merge-base HEAD "refs/heads/$1" 2>/dev/null) || exit 0
            echo "Merge base with $1: $(git rev-parse --short=12 "$b")"
            echo "Last commits of the head:"
            git log -5 --format='%h %s' HEAD
            echo "Changed files against the merge base (git diff --stat $(git rev-parse --short=12 "$b") HEAD):"
            git diff --stat=120 "$b" HEAD | awk '{ if (NR > 1 && NR - 1 <= 40) print prev; prev = $0 }
              END { if (NR - 1 > 40) print "… " NR - 1 - 40 " more files"; if (NR > 0) print prev }'
            """;

    @Override
    public String prefix() {
        return RepositoryLoadPath.PREFIX;
    }

    @Override
    public String index(long workspaceId, long accountId) {
        var projects = preparer.permittedRepositories(workspaceId).orElse(null);
        if (projects == null) return "";
        var host = hostOf(projects.serverUrl());
        var permitted = permitted(workspaceId, projects);
        if (host.isEmpty() || permitted.isEmpty() || !checkouts.enabled()) {
            return "";
        }
        List<CheckoutRepository> visible = readable(workspaceId, accountId, permitted);
        if (visible.isEmpty()) {
            return "## repos/\n\n" + NONE_CONFIRMED + "\n";
        }
        String review = review(projects.kind());
        StringBuilder section = new StringBuilder("## repos/\n\n")
                .append("Repositories that `load_context` loads here, with their Git history. ")
                .append(CONFIRMED_ONLY)
                .append(" A load without a ref")
                .append(" takes the default branch. Add `@<branch>`, `@<commit sha>`");
        if (review != null) {
            section.append(" or `@").append(review).append("/<number>`");
        }
        section.append(" for another version. Then read and search the files, and use `git log`, `git show`,")
                .append(" `git diff` and `git blame` in the repository's directory.\n\n");
        visible.stream()
                .sorted(Comparator.comparing(CheckoutRepository::path))
                .limit(LISTED_REPOSITORIES)
                .forEach(repository -> {
                    section.append("- `")
                            .append(RepositoryLoadPath.PREFIX)
                            .append(host.get())
                            .append('/')
                            .append(repository.path())
                            .append('`');
                    String defaultBranch = repository.defaultBranch();
                    if (defaultBranch != null) {
                        section.append(", default branch `")
                                .append(defaultBranch)
                                .append('`');
                    }
                    List<Integer> open = pullRequests.findNumbersByRepositoryIdAndState(
                            repository.id(), Issue.State.OPEN, Limit.of(LISTED_PULL_REQUESTS));
                    if (!open.isEmpty() && review != null) {
                        section.append(", open: ")
                                .append(open.stream()
                                        .map(number ->
                                                ScmItemAccess.nativeNumber(projects.kind(), "pull request", number))
                                        .collect(Collectors.joining(", ")));
                    }
                    section.append('\n');
                });
        if (visible.size() > LISTED_REPOSITORIES) {
            section.append("- and ")
                    .append(visible.size() - LISTED_REPOSITORIES)
                    .append(" more\n");
        }
        return section.toString();
    }

    /**
     * The repositories of the developer's most recent pull requests first, then the others, at most
     * {@link #SITUATION_REPOSITORIES}: each with its default branch and the developer's open reviews, at most
     * {@link #SITUATION_REVIEWS}.
     */
    @Override
    @Transactional(readOnly = true)
    public String situation(long workspaceId, long accountId) {
        var projects = preparer.permittedRepositories(workspaceId).orElse(null);
        if (projects == null) return "";
        var host = hostOf(projects.serverUrl());
        var visible = readable(workspaceId, accountId, permitted(workspaceId, projects));
        if (host.isEmpty() || visible.isEmpty() || !checkouts.enabled()) {
            return "";
        }
        String review = review(projects.kind());
        Map<String, CheckoutRepository> byName = new LinkedHashMap<>();
        visible.stream()
                .sorted(Comparator.comparing(CheckoutRepository::path))
                .forEach(repository -> byName.put(repository.path(), repository));
        Map<String, List<Integer>> open = new LinkedHashMap<>();
        work.actors(workspaceId, accountId)
                .filter(actors -> !actors.userIds().isEmpty())
                .map(actors -> authoredWork.findRecentAuthoredPullRequests(
                        workspaceId, actors.providerId(), actors.userIds(), PageRequest.of(0, SITUATION_AUTHORED)))
                .orElse(List.of())
                .forEach(pullRequest -> {
                    var repository = pullRequest.getRepository();
                    if (repository == null || !byName.containsKey(repository.getNameWithOwner())) return;
                    List<Integer> numbers =
                            open.computeIfAbsent(repository.getNameWithOwner(), ignored -> new ArrayList<>());
                    if (pullRequest.getState() == Issue.State.OPEN) numbers.add(pullRequest.getNumber());
                });
        byName.keySet().forEach(name -> open.putIfAbsent(name, List.of()));
        StringBuilder line =
                new StringBuilder("Repositories you can load now, their recent work first (INDEX.md lists all):");
        int listed = 0;
        for (var entry : open.entrySet()) {
            if (listed == SITUATION_REPOSITORIES) break;
            var repository = byName.get(entry.getKey());
            StringBuilder item = new StringBuilder(" ")
                    .append(RepositoryLoadPath.PREFIX)
                    .append(host.get())
                    .append('/')
                    .append(entry.getKey());
            String defaultBranch = repository == null ? null : repository.defaultBranch();
            List<String> details = new ArrayList<>();
            if (defaultBranch != null) details.add("default " + defaultBranch);
            if (review != null && !entry.getValue().isEmpty()) {
                details.add("your open "
                        + entry.getValue().stream()
                                .limit(SITUATION_REVIEWS)
                                .map(number -> "@" + review + "/" + number)
                                .collect(Collectors.joining(" "))
                        + (entry.getValue().size() > SITUATION_REVIEWS
                                ? " and " + (entry.getValue().size() - SITUATION_REVIEWS) + " more"
                                : ""));
            }
            if (!details.isEmpty())
                item.append(" (").append(String.join("; ", details)).append(')');
            item.append(';');
            if (line.length() + item.length() > ContextLoader.SITUATION_CHARS) break;
            line.append(item);
            listed++;
        }
        return listed == 0 ? "" : line.substring(0, line.length() - 1) + ".";
    }

    @Override
    public Loaded load(long workspaceId, long accountId, String path, BooleanSupplier abandoned) {
        RepositoryLoadPath parsed = RepositoryLoadPath.parse(path).orElseThrow(() -> notVisible(path));
        var projects = preparer.permittedRepositories(workspaceId).orElseThrow(() -> notVisible(path));
        if (!hostOf(projects.serverUrl()).map(parsed.host()::equals).orElse(false)) {
            throw notVisible(path);
        }
        var repository = readable(workspaceId, accountId, permitted(workspaceId, projects)).stream()
                .filter(candidate -> candidate.path().equals(parsed.repository()))
                .findFirst()
                .orElseThrow(() -> notVisible(path));
        String asked = parsed.ref();
        String defaultBranch = repository.defaultBranch();
        String ref;
        if (asked != null) {
            ref = asked;
        } else if (defaultBranch != null) {
            ref = defaultBranch;
        } else {
            throw new ContextLoadException(
                    ContextLoadException.Code.REF_NOT_FOUND,
                    parsed.folderPath() + " has no known default branch. Load it with @<branch>.");
        }
        RepositoryCheckouts.Checkout checkout;
        try {
            // The default branch comes along as a local branch, so that `git diff <default>...HEAD` works as in a
            // clone. No other branch, tag or review ref does.
            String base = defaultBranch == null || defaultBranch.equals(ref) ? null : defaultBranch;
            checkout = checkouts.checkout(workspaceId, parsed.repository(), ref, base, abandoned);
        } catch (RepositoryCheckoutException refused) {
            ContextLoadException.Code code = switch (refused.code()) {
                case REPOSITORY_NOT_VISIBLE -> ContextLoadException.Code.NOT_VISIBLE;
                case REF_NOT_FOUND -> ContextLoadException.Code.REF_NOT_FOUND;
                case MIRROR_UNAVAILABLE -> ContextLoadException.Code.UNAVAILABLE;
            };
            String text = switch (code) {
                case NOT_VISIBLE -> notVisibleText(path);
                case REF_NOT_FOUND -> "No commit for " + ref + " in " + parsed.folderPath() + ".";
                case UNAVAILABLE -> "The repository cannot be loaded now. Do not retry in this answer.";
            };
            throw new ContextLoadException(code, text, refused);
        }
        String sha = checkout.head();
        String cite = "@" + sha.substring(0, 7);
        String folderPath = parsed.folderPath();
        long repositoryId = repository.id();
        return new Loaded() {
            @Override
            public String path() {
                return folderPath;
            }

            @Override
            public long repositoryId() {
                return repositoryId;
            }

            @Override
            public Path directory() {
                return checkout.directory();
            }

            @Override
            public Version version() {
                return new Version(ref, sha, cite);
            }

            @Override
            public String note() {
                String baseSha = checkout.base();
                String branches = "`" + ref + "` at " + sha.substring(0, 12)
                        + (baseSha == null || defaultBranch == null
                                ? ""
                                : ", and the default branch `" + defaultBranch + "` at " + baseSha.substring(0, 12));
                return "Loaded " + folderPath + " at " + ref + ", with the Git history that these commits reach."
                        + " Local branches: " + branches + ". HEAD is " + sha.substring(0, 12)
                        + ". To read another branch, tag or commit, load it: " + folderPath + "@<name>."
                        + " Cite its code as <file path in the repository>:<line>" + cite + ".";
            }

            @Override
            public List<String> summary() {
                boolean review = REVIEW_REF.matcher(ref).matches();
                return review && defaultBranch != null && checkout.base() != null
                        ? List.of("sh", "-c", REVIEW_SUMMARY, "summary", defaultBranch)
                        : List.of();
            }

            @Override
            public void close() {
                checkout.close();
            }
        };
    }

    /** The repositories the workspace may read: monitored on an active connection, and hidden by no team. */
    private List<CheckoutRepository> permitted(
            long workspaceId, ReviewRepositoryPreparer.PermittedRepositories projects) {
        Set<Long> hidden = Set.copyOf(teamRepositorySettings.findHiddenRepositoryIdsByWorkspace(workspaceId));
        return projects.repositories().stream()
                .filter(repository -> !hidden.contains(repository.id()))
                .toList();
    }

    /** Those of {@code permitted} that the developer is confirmed to read: a load brings everyone's work with it. */
    private List<CheckoutRepository> readable(long workspaceId, long accountId, List<CheckoutRepository> permitted) {
        Set<Long> confirmed = access.confirmedForAll(
                workspaceId, permitted.stream().map(CheckoutRepository::id).toList(), () -> List.of(accountId));
        return permitted.stream()
                .filter(repository -> confirmed.contains(repository.id()))
                .toList();
    }

    static Optional<String> hostOf(String serverUrl) {
        try {
            String host = URI.create(serverUrl).getHost();
            return Optional.ofNullable(host).map(name -> name.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static @Nullable String review(IntegrationKind kind) {
        return switch (kind) {
            case GITHUB -> "pull";
            case GITLAB -> "merge-request";
            default -> null;
        };
    }

    private static ContextLoadException notVisible(String path) {
        return new ContextLoadException(ContextLoadException.Code.NOT_VISIBLE, notVisibleText(path));
    }

    /** One text for every repository the developer cannot load here, so that none can be told apart. */
    private static String notVisibleText(String path) {
        return "No repository at " + path + " that you can load here. INDEX.md lists the repositories you can"
                + " load.";
    }
}
