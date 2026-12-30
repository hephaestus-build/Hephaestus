package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.context.ConversationContextQueryRepository;
import de.tum.cit.aet.hephaestus.work.scm.context.ScmConversationWorkQuery;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer.CheckoutRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamRepositorySettingsRepository;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoadException;
import de.tum.cit.aet.hephaestus.work.spi.ContextLoader;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckoutException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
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

    private final ScmRepositoryCheckouts checkouts;
    private final ReviewRepositoryPreparer preparer;
    private final WorkspaceTeamRepositorySettingsRepository teamRepositorySettings;
    private final PullRequestRepository pullRequests;
    private final ScmConversationWorkQuery work;
    private final ConversationContextQueryRepository authoredWork;
    private final RepositoryReadAccess access;
    private final IntegrationManifestRegistry manifests;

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
        var permitted = permitted(workspaceId);
        if (permitted.isEmpty() || !checkouts.enabled()) return "";
        var grants = access.features(workspaceId, accountId);
        var visible = readable(grants, permitted);
        if (visible.isEmpty()) {
            return "## repos/\n\n" + NONE_CONFIRMED + "\n";
        }
        StringBuilder section = new StringBuilder("## repos/\n\n")
                .append("Repositories that `load_context` loads here, with their Git history. ")
                .append(CONFIRMED_ONLY)
                .append(" A load without a ref")
                .append(" takes the default branch. Add `@<branch>`, `@<commit sha>`");
        visible.stream()
                .map(CheckoutRepository::kind)
                .distinct()
                .flatMap(kind -> ScmManifest.find(manifests, kind).stream())
                .forEach(manifest -> section.append(" or `@")
                        .append(manifest.addresses().reviewPrefix())
                        .append("/<number>`"));
        section.append(" for another version. Then read and search the files, and use `git log`, `git show`,")
                .append(" `git diff` and `git blame` in the repository's directory.\n\n");
        visible.stream()
                .sorted(Comparator.comparing(CheckoutRepository::path))
                .limit(LISTED_REPOSITORIES)
                .forEach(repository -> {
                    var manifest =
                            ScmManifest.find(manifests, repository.kind()).orElse(null);
                    section.append("- `").append(folder(repository)).append('`');
                    String defaultBranch = repository.defaultBranch();
                    if (defaultBranch != null) {
                        section.append(", default branch `")
                                .append(defaultBranch)
                                .append('`');
                    }
                    if (!changes(grants, repository)) return;
                    List<Integer> open = pullRequests.findNumbersByRepositoryIdAndState(
                            repository.id(), Issue.State.OPEN, Limit.of(LISTED_PULL_REQUESTS));
                    if (!open.isEmpty() && manifest != null) {
                        section.append(", open: ")
                                .append(open.stream()
                                        .map(number -> manifest.nativeNumber(ScmItemEvents.PULL_REQUEST, number))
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
        var grants = access.features(workspaceId, accountId);
        var visible = readable(grants, permitted(workspaceId));
        if (visible.isEmpty() || !checkouts.enabled()) return "";
        Map<Long, CheckoutRepository> byId = new LinkedHashMap<>();
        visible.stream()
                .sorted(Comparator.comparing(ScmContextLoader::folder))
                .forEach(repository -> byId.put(repository.id(), repository));
        Map<Long, List<Integer>> open = new LinkedHashMap<>();
        ScmConversationWorkQuery.recent(
                        work.actors(workspaceId, accountId),
                        SITUATION_AUTHORED,
                        actors -> authoredWork.findRecentAuthoredPullRequests(
                                workspaceId,
                                actors.providerId(),
                                actors.userIds(),
                                PageRequest.of(0, SITUATION_AUTHORED)),
                        ScmConversationWorkQuery::lastUpdated)
                .forEach(pullRequest -> {
                    var repository = pullRequest.getRepository();
                    if (repository == null) return;
                    var readable = byId.get(repository.getId());
                    if (readable == null || !changes(grants, readable)) return;
                    List<Integer> numbers = open.computeIfAbsent(repository.getId(), ignored -> new ArrayList<>());
                    if (pullRequest.getState() == Issue.State.OPEN) numbers.add(pullRequest.getNumber());
                });
        byId.keySet().forEach(id -> open.putIfAbsent(id, List.of()));
        StringBuilder line =
                new StringBuilder("Repositories you can load now, their recent work first (INDEX.md lists all):");
        int listed = 0;
        for (var entry : open.entrySet()) {
            if (listed == SITUATION_REPOSITORIES) break;
            var repository = Objects.requireNonNull(byId.get(entry.getKey()));
            var manifest = ScmManifest.find(manifests, repository.kind()).orElse(null);
            StringBuilder item = new StringBuilder(" ").append(folder(repository));
            String defaultBranch = repository.defaultBranch();
            List<String> details = new ArrayList<>();
            if (defaultBranch != null) details.add("default " + defaultBranch);
            if (manifest != null && !entry.getValue().isEmpty()) {
                details.add("your open "
                        + entry.getValue().stream()
                                .limit(SITUATION_REVIEWS)
                                .map(number -> "@" + manifest.addresses().reviewPrefix() + "/" + number)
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
        var grants = access.features(workspaceId, accountId);
        var matches = readable(grants, permitted(workspaceId)).stream()
                .filter(candidate -> folder(candidate).equals(parsed.folderPath()))
                .toList();
        if (matches.size() != 1) throw notVisible(path);
        var repository = matches.getFirst();
        String asked = parsed.ref();
        String defaultBranch = repository.defaultBranch();
        String ref;
        if (asked != null) {
            if (!changes(grants, repository)
                    && ScmManifest.find(manifests, repository.kind())
                            .map(manifest ->
                                    asked.startsWith(manifest.addresses().reviewPrefix() + "/"))
                            .orElse(false)) throw notVisible(path);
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
            checkout = checkouts.checkoutProject(workspaceId, repository, ref, base, abandoned);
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
                boolean review = ScmManifest.find(manifests, repository.kind())
                        .flatMap(adapter -> adapter.reviewNumber(ref))
                        .isPresent();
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

    private static String folder(CheckoutRepository repository) {
        return RepositoryLoadPath.PREFIX + hostOf(repository.serverUrl()).orElseThrow() + "/" + repository.path();
    }

    private List<CheckoutRepository> permitted(long workspaceId) {
        Set<Long> hidden = Set.copyOf(teamRepositorySettings.findHiddenRepositoryIdsByWorkspace(workspaceId));
        return preparer.permittedRepositories(workspaceId).stream()
                .filter(repository -> !hidden.contains(repository.id())
                        && hostOf(repository.serverUrl()).isPresent())
                .toList();
    }

    /** The load path has no account segment. Refuse collisions even if only one import is readable. */
    private static List<CheckoutRepository> readable(
            Map<Source, Set<Feature>> confirmed, List<CheckoutRepository> permitted) {
        var byFolder = permitted.stream().collect(Collectors.groupingBy(ScmContextLoader::folder));
        return byFolder.values().stream()
                .filter(matches -> matches.size() == 1)
                .map(List::getFirst)
                .filter(repository -> confirmed
                        .getOrDefault(new Source(repository.connectionId(), repository.id()), Set.of())
                        .contains(Feature.FILES))
                .toList();
    }

    private static boolean changes(Map<Source, Set<Feature>> grants, CheckoutRepository repository) {
        return grants.getOrDefault(new Source(repository.connectionId(), repository.id()), Set.of())
                .contains(Feature.CHANGES);
    }

    static Optional<String> hostOf(String serverUrl) {
        try {
            String host = URI.create(serverUrl).getHost();
            return Optional.ofNullable(host).map(name -> name.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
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
