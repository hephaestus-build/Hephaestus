package de.tum.cit.aet.hephaestus.agentruns.practice.live;

import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeRunnerProfile;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.task.Task;
import de.tum.cit.aet.hephaestus.agentruns.task.TaskEnvelope;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionValidator;
import de.tum.cit.aet.hephaestus.practices.version.PracticeItemOptions;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.FileItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.PullRequestReviewItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.RepositoryItemDescriptor;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class PracticeCriteriaCaseFixtures {
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final BundledPracticeCatalog CATALOG = catalog();
    static final Path FIXTURE_DIR =
            Path.of("src/test/resources/agent/live-practice").toAbsolutePath();

    /** Where {@code pi-change.ts} writes the change view ({@code CHANGE_ROOT} there). */
    static final String CHANGE_VIEW_PREFIX = "work/change/";

    static final String COMMITS = "context/commits.json";

    static final String DEFAULT_TITLE = "Add the change shown in the captured files";

    static final String COMMENTS = "context/comments.json";

    /**
     * The source each staged context file belongs to; any other context file is the work's core record, and
     * {@link #COMMENTS} belongs to the work's own comments source.
     */
    private static final Map<String, String> CONTEXT_KINDS = Map.of(
            "context/change.json",
            "scm.pull-request.diff",
            COMMITS,
            "scm.pull-request.core",
            "context/review_threads.json",
            "scm.review-threads",
            "context/general_comments.json",
            "scm.general-review-comments",
            "context/linked_work_items.json",
            "scm.linked-work-items");

    private PracticeCriteriaCaseFixtures() {}

    static BundledPracticeCatalog catalog() {
        var sources = new ClasspathSourceCatalogRegistry(MAPPER, Clock.systemUTC());
        var items = new PracticeItemOptions(new ItemDescriptorRegistry(List.of(
                new PullRequestItemDescriptor(),
                new PullRequestReviewItemDescriptor(),
                new IssueItemDescriptor(),
                new FileItemDescriptor(),
                new RepositoryItemDescriptor(),
                new ThreadItemDescriptor(),
                new DocumentItemDescriptor())));
        return new BundledPracticeCatalogLoader(MAPPER, new PracticeDefinitionValidator(sources, items)).catalog();
    }

    private static String content(Path file) throws IOException {
        String text = Files.readString(file).strip();
        return text.isEmpty() || text.equals("[]") || text.equals("{}") ? "EMPTY" : "NON_EMPTY";
    }

    /** Where a {@code repo/} key of a case lives in the checkout; a base file can only be repository content. */
    private static Path repositoryFile(Path workspace, String key) throws IOException {
        if (!key.startsWith("repo/") || key.contains("..")) {
            throw new IllegalArgumentException("A base file must be a repo/ path: " + key);
        }
        Path file = workspace.resolve(SandboxLayout.REPO_MOUNT_RELATIVE + key.substring("repo/".length()));
        Files.createDirectories(file.getParent());
        return file;
    }

    static Map<String, JsonNode> stage(Path workspace, JsonNode scenario) throws IOException, InterruptedException {
        return stage(workspace, scenario, PracticeCriteriaCaseFixtures::deriveChangeView);
    }

    /** As {@link #stage(Path, JsonNode)}, with the change view derived by {@code changeView}. */
    static Map<String, JsonNode> stage(Path workspace, JsonNode scenario, ChangeView changeView)
            throws IOException, InterruptedException {
        Path repo = workspace.resolve(SandboxLayout.REPO_MOUNT_RELATIVE);
        Files.deleteIfExists(repo);
        Files.createDirectories(repo);
        Files.createDirectories(workspace.resolve(".home"));
        Files.writeString(workspace.resolve(SandboxLayout.NODE_PACKAGE_JSON_FILENAME), "{\"type\":\"module\"}\n");
        Files.createDirectories(workspace.resolve(SandboxLayout.PRACTICES_PREFIX));
        Files.createDirectories(workspace.resolve("context/docs"));
        Files.writeString(workspace.resolve("context/description.md"), "");
        // A case may start from earlier work: its base files are the base commit, and its files are the whole tree
        // at head, so a base file that the files leave out is removed by the change.
        JsonNode baseFiles = scenario.path("baseFiles");
        for (var entry : baseFiles.properties()) {
            Files.writeString(
                    repositoryFile(workspace, entry.getKey()), entry.getValue().asString());
        }
        String base = commit(repo, "Start the fixture");
        for (var entry : baseFiles.properties()) {
            if (!scenario.path("files").has(entry.getKey())) {
                Files.delete(repositoryFile(workspace, entry.getKey()));
            }
        }
        boolean issue = scenario.path("workType").asString().equals("issue");
        String coreKind = issue ? "scm.issue.core" : "scm.pull-request.core";
        String commentsKind = issue ? "scm.issue.comments" : "scm.pull-request.comments";
        Map<String, String> contextKinds = new HashMap<>(CONTEXT_KINDS);
        contextKinds.put(COMMENTS, commentsKind);
        // One home per file: a file the scenario supplies is staged as supplied, and a default fills only
        // what it leaves out. A path the scenario omits is left uncaptured rather than generated.
        Map<String, String> files = new LinkedHashMap<>();
        Set<String> omitted = new HashSet<>();
        scenario.path("omit").forEach(path -> omitted.add(path.asString()));
        for (var entry : scenario.path("files").properties()) {
            boolean repositoryFile = entry.getKey().startsWith("repo/");
            String relative = repositoryFile
                    ? SandboxLayout.REPO_MOUNT_RELATIVE + entry.getKey().substring("repo/".length())
                    : entry.getKey();
            Path file = workspace.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue().asString());
            files.put(relative, repositoryFile ? "scm.repository.tree" : contextKinds.getOrDefault(relative, coreKind));
        }
        if (!scenario.path("files").has(COMMENTS)) {
            Files.writeString(workspace.resolve(COMMENTS), "[]\n");
        }
        String head = commit(repo, "Add captured files");
        // As the capture stages a checkout: the head detached, and the refs the container may see, none here.
        detach(repo, head);
        Files.writeString(repo.resolve(".git/" + GitRepositoryManager.CAPTURED_REFS), "");
        Files.write(
                workspace.resolve("context/change.json"),
                MAPPER.writeValueAsBytes(Map.of("base_sha", base, "head_sha", head)));
        String description = Files.readString(workspace.resolve("context/description.md"));
        ObjectNode metadata = issue
                ? LiveWorkRecords.issue(DEFAULT_TITLE, description)
                : LiveWorkRecords.pullRequest(head, DEFAULT_TITLE, description, 1);
        if (scenario.path("files").has("context/metadata.json")) {
            // The scenario's own fields win; the defaults only fill the fields it leaves out.
            MAPPER.readTree(scenario.path("files").path("context/metadata.json").asString())
                    .properties()
                    .forEach(field -> metadata.set(field.getKey(), field.getValue()));
        }
        Files.write(workspace.resolve("context/metadata.json"), LiveWorkRecords.staged(metadata));

        Path practices = workspace.resolve(SandboxLayout.PRACTICES_PREFIX);
        try (var existing = Files.list(practices)) {
            for (Path file : existing.toList()) {
                Files.delete(file);
            }
        }
        ArrayNode index = MAPPER.createArrayNode();
        var definitions = new LinkedHashMap<String, JsonNode>();
        for (var practice : CATALOG.practices()) {
            String slug = practice.slug();
            if (!scenario.path("expected").has(slug)) {
                continue;
            }

            var definition = MAPPER.valueToTree(practice.definition().definition());
            definitions.put(slug, definition);
            long id = index.size() + 1L;
            ObjectNode entry = index.addObject()
                    .put("slug", slug)
                    .put("name", definition.path("name").asString())
                    .put("versionId", Long.toString(id));
            var limits = entry.putArray("knownLimitations");
            definition
                    .path("reviewedBy")
                    .path("limits")
                    .forEach(limit -> limits.add(limit.path("description").asString()));
            var exhaustive = entry.putArray("exhaustiveSources");
            var reads = entry.putArray("readsSources");
            for (var source : definition.path("reads").path("sources")) {
                reads.add(source.path("source").asString());
                if (source.path("need").asString().equals("COMPLETE"))
                    exhaustive.add(source.path("source").asString());
            }
            Files.writeString(
                    practices.resolve(slug + ".md"), definition.path("criteria").asString());
        }
        Files.write(workspace.resolve(SandboxLayout.PRACTICES_PREFIX + "index.json"), MAPPER.writeValueAsBytes(index));
        TaskEnvelope envelope = TaskEnvelope.of(
                UUID.randomUUID(),
                UUID.randomUUID(),
                0,
                1L,
                new Task("Review the captured " + scenario.path("workType").asString()
                        + " in context/description.md, context/metadata.json, "
                        + "context/docs/ and work/change/diff.patch. The checkout is "
                        + SandboxLayout.REPO_MOUNT_RELATIVE + ". "
                        + "Read inputs/practices/index.json and each listed practice. "
                        + "Submit one justified result for each listed practice. "
                        + "Follow " + SandboxLayout.ORCHESTRATOR_PATH + "."));
        Files.write(workspace.resolve(SandboxLayout.TASK_ENVELOPE_FILENAME), MAPPER.writeValueAsBytes(envelope));
        changeView.derive(workspace);
        JsonNode changedFiles = MAPPER.readTree(
                        workspace.resolve(CHANGE_VIEW_PREFIX + "files.json").toFile())
                .path("files");
        boolean commitsCaptured = !omitted.contains(COMMITS);
        if (commitsCaptured && !scenario.path("files").has(COMMITS)) {
            Files.write(
                    workspace.resolve(COMMITS),
                    MAPPER.writeValueAsBytes(Map.of(
                            "commits",
                            List.of(Map.of(
                                    "sha",
                                    head,
                                    "message",
                                    "Add captured files",
                                    "parents",
                                    List.of(base),
                                    "files",
                                    changedFiles)))));
        }
        Map<String, String> contents = new LinkedHashMap<>();
        contents.put(coreKind, "NON_EMPTY");
        contents.put(
                "scm.pull-request.diff",
                Files.size(workspace.resolve(CHANGE_VIEW_PREFIX + "diff.patch")) == 0 ? "EMPTY" : "NON_EMPTY");
        contents.put(commentsKind, content(workspace.resolve(COMMENTS)));
        contents.put("scm.repository.tree", changedFiles.isEmpty() ? "EMPTY" : "NON_EMPTY");
        for (String file : List.of("diff.patch", "files.json", "description.authored.md")) {
            files.putIfAbsent(CHANGE_VIEW_PREFIX + file, "scm.pull-request.diff");
        }
        for (String file : List.of("context/description.md", "context/metadata.json", COMMENTS)) {
            files.putIfAbsent(file, contextKinds.getOrDefault(file, coreKind));
        }
        files.putIfAbsent("context/change.json", "scm.pull-request.diff");
        // Admission verifies every quote of code against the captured checkout, which these witnesses name.
        LiveRunnerWorkspace.CHECKOUT_WITNESSES.forEach(witness -> files.put(witness, "scm.repository.tree"));
        if (commitsCaptured) {
            files.putIfAbsent(COMMITS, CONTEXT_KINDS.get(COMMITS));
        }
        for (var file : files.entrySet()) {
            contents.putIfAbsent(file.getValue(), content(workspace.resolve(file.getKey())));
        }
        var manifest = LiveRunnerWorkspace.manifest(workspace, files);
        manifest.put("itemKind", issue ? "scm.issue" : "scm.pull_request");
        for (var source : manifest.path("sources")) {
            source.withObjectProperty("state")
                    .put("content", contents.get(source.path("kind").asString()));
        }
        Files.write(workspace.resolve(SandboxLayout.MANIFEST_PATH), MAPPER.writeValueAsBytes(manifest));
        return definitions;
    }

    /** Commits the whole tree of {@code repo}, which it makes when there is none, and returns the commit's id. */
    private static String commit(Path repo, String message) throws IOException {
        try (var git = Git.init().setDirectory(repo.toFile()).call()) {
            // The first add stages what is gone, the second one what is new.
            git.add().addFilepattern(".").setUpdate(true).call();
            git.add().addFilepattern(".").call();
            return git.commit()
                    .setAllowEmpty(true)
                    .setSign(false)
                    .setAuthor("Example Developer", "developer@example.org")
                    .setCommitter("Example Developer", "developer@example.org")
                    .setMessage(message)
                    .call()
                    .name();
        } catch (GitAPIException failure) {
            throw new IOException("Could not commit the fixture's tree", failure);
        }
    }

    private static void detach(Path repo, String commit) throws IOException {
        try (var git = Git.open(repo.toFile())) {
            git.checkout().setName(commit).call();
        } catch (GitAPIException failure) {
            throw new IOException("Could not check out the fixture's head", failure);
        }
    }

    /** Derives {@link #CHANGE_VIEW_PREFIX} of a staged workspace. */
    @FunctionalInterface
    interface ChangeView {
        void derive(Path workspace) throws IOException, InterruptedException;
    }

    /** Derives the change view of the workspace that is the current directory. */
    private static final String WRITE_CHANGE_VIEW = "const change = readChange('"
            + SandboxLayout.CONTEXT_PREFIX.replaceFirst("/$", "") + "');"
            + " if (change !== null) writeChangeView('.', '"
            + SandboxLayout.REPO_MOUNT_RELATIVE.replaceFirst("/$", "") + "', change,"
            + " readDescription('" + SandboxLayout.CONTEXT_PREFIX.replaceFirst("/$", "") + "'));";

    private static final String IMPORT_CHANGE_VIEW =
            "import { readChange, readDescription, writeChangeView } from './pi-change.js';";

    /**
     * The change view that the runner derives at its start ({@code writeChangeView} in {@code pi-change.js}), derived
     * here as well, because the staged sources are checked against it before any runner starts. The runner's modules
     * are staged first, as a sandbox stages them, so that {@code pi-change.js} finds every module that it imports.
     */
    static void deriveChangeView(Path workspace) throws IOException, InterruptedException {
        stageRunnerModules(workspace);
        fixtureCommand(workspace, "node", "--input-type=module", "-e", IMPORT_CHANGE_VIEW + WRITE_CHANGE_VIEW);
    }

    /**
     * As {@link #deriveChangeView}, for many workspaces with one Node process, which reads the runner's modules once. It
     * reads one workspace a line and answers one line for each.
     */
    static final class SharedChangeView implements ChangeView, AutoCloseable {
        private static final String DONE = "done";

        private final Process process;
        private final BufferedWriter asks;
        private final BufferedReader answers;

        /** @param modules the empty directory to stage the runner's modules in */
        SharedChangeView(Path modules) throws IOException {
            stageRunnerModules(modules);
            Files.writeString(modules.resolve(SandboxLayout.NODE_PACKAGE_JSON_FILENAME), "{\"type\":\"module\"}\n");
            process = command(
                            modules,
                            "node",
                            "--input-type=module",
                            "-e",
                            "import { createInterface } from 'node:readline';" + IMPORT_CHANGE_VIEW
                                    + " for await (const workspace of createInterface({ input: process.stdin })) {"
                                    + " try { process.chdir(workspace); " + WRITE_CHANGE_VIEW
                                    + " console.log('" + DONE + "'); }"
                                    + " catch (failure) { console.log(JSON.stringify(String(failure.stack))); } }")
                    .start();
            asks = process.outputWriter(StandardCharsets.UTF_8);
            answers = process.inputReader(StandardCharsets.UTF_8);
        }

        @Override
        public void derive(Path workspace) throws IOException, InterruptedException {
            asks.write(workspace + "\n");
            asks.flush();
            var answer = new CompletableFuture<@Nullable String>();
            Thread.startVirtualThread(() -> {
                try {
                    answer.complete(answers.readLine());
                } catch (IOException failure) {
                    answer.completeExceptionally(failure);
                }
            });
            try {
                String line = answer.get(30, TimeUnit.SECONDS);
                if (!DONE.equals(line)) throw new IOException("No change view of " + workspace + ": " + line);
            } catch (ExecutionException | TimeoutException failure) {
                throw new IOException("No change view of " + workspace, failure);
            }
        }

        @Override
        public void close() {
            process.destroyForcibly();
        }
    }

    /**
     * The runner and the modules that a sandbox stages beside it ({@link PracticeRunnerProfile}), from the classpath.
     * {@code RunnerProfileSidecarTest} keeps that set closed under the runner's relative imports.
     */
    static void stageRunnerModules(Path workspace) throws IOException {
        var profile = new PracticeRunnerProfile();
        var modules = new ArrayList<String>();
        modules.add(profile.runnerScript());
        modules.addAll(profile.sidecarScripts());
        for (String module : modules) {
            try (var input = new ClassPathResource("agent/" + module).getInputStream()) {
                Files.copy(input, workspace.resolve(module), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /** A process in {@code workspace}, which only the path and an empty home reach. */
    private static ProcessBuilder command(Path workspace, String... command) {
        ProcessBuilder builder =
                new ProcessBuilder(command).directory(workspace.toFile()).redirectErrorStream(true);
        String path = builder.environment().getOrDefault("PATH", "/usr/local/bin:/usr/bin:/bin");
        builder.environment().clear();
        builder.environment().put("PATH", path);
        builder.environment().put("HOME", workspace.resolve(".home").toString());
        return builder;
    }

    static String fixtureCommand(Path workspace, String... command) throws IOException, InterruptedException {
        Path log = Files.createTempFile(workspace, "fixture-command-", ".log");
        try {
            Process process =
                    command(workspace, command).redirectOutput(log.toFile()).start();
            try {
                process.getOutputStream().close();
                if (!process.waitFor(30, TimeUnit.SECONDS)) {
                    throw new IOException(
                            "Fixture command timed out: " + String.join(" ", command) + "\n" + Files.readString(log));
                }
                String output = Files.readString(log);
                if (process.exitValue() != 0) {
                    throw new IOException("Fixture command failed (exit " + process.exitValue() + "): "
                            + String.join(" ", command) + "\n" + output);
                }
                return output;
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly().waitFor();
                }
            }
        } finally {
            Files.deleteIfExists(log);
        }
    }
}
