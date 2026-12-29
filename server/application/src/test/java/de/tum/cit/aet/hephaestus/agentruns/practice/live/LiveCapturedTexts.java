package de.tum.cit.aet.hephaestus.agentruns.practice.live;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCitableTexts;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryDiff;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import tools.jackson.databind.json.JsonMapper;

/**
 * The texts that a live fixture's review may read and quote, stored by the capture's own code: a review reads the change
 * from them, so a folder without them shows it no change.
 *
 * @param files each captured file, with the source that captured it
 */
record LiveCapturedTexts(Map<String, String> files, List<CitableText> texts) {

    static final String CHANGE = SandboxLayout.CONTEXT_PREFIX + "change.json";
    private static final String DIFF = "scm.pull-request.diff";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** Writes the record of the change between the commits, with the diff that the capture stores. */
    static void writeChange(Path workspace, String base, String head) throws IOException {
        try (var git = checkout(workspace)) {
            var repository = git.getRepository();
            var from = ObjectId.fromString(base);
            var to = ObjectId.fromString(head);
            var change = MAPPER.createObjectNode().put("base_sha", base).put("head_sha", head);
            change.set(
                    "changed_paths",
                    MAPPER.valueToTree(RepositoryDiff.changedPaths(repository, from, to).stream()
                            .sorted()
                            .toList()));
            change.put("diff", RepositoryDiff.unifiedDiff(repository, from, to));
            change.putArray("left_out");
            Files.write(workspace.resolve(CHANGE), MAPPER.writeValueAsBytes(change));
        }
    }

    /** Stages the texts of the captured files, of the change and of the checkout beside {@code captured}. */
    static LiveCapturedTexts stage(Path workspace, Map<String, String> captured) throws IOException {
        var bytes = new LinkedHashMap<String, byte[]>();
        for (String path : captured.keySet())
            if (path.startsWith(SandboxLayout.CONTEXT_PREFIX))
                bytes.put(path, Files.readAllBytes(workspace.resolve(path)));
        var texts = new ArrayList<>(ScmCitableTexts.files(
                bytes, path -> new SourceKind(Objects.requireNonNull(captured.get(path))), MAPPER));
        var change = MAPPER.readTree(workspace.resolve(CHANGE).toFile());
        String head = change.path("head_sha").asString();
        try (var git = checkout(workspace)) {
            texts.addAll(changed(git, change.path("base_sha").asString(), head, bytes));
        }
        texts.addAll(ScmCitableTexts.tree(workspace.resolve(SandboxLayout.REPO_MOUNT_RELATIVE), head));
        var files = new LinkedHashMap<>(captured);
        for (var file : bytes.entrySet()) {
            if (captured.containsKey(file.getKey())) continue;
            Path target = workspace.resolve(file.getKey());
            Files.createDirectories(target.getParent());
            Files.write(target, file.getValue());
            var record = ScmCitableTexts.recordSource(file.getKey());
            files.put(file.getKey(), record == null ? DIFF : record.value());
        }
        return new LiveCapturedTexts(files, texts);
    }

    private static List<CitableText> changed(Git git, String base, String head, Map<String, byte[]> files)
            throws IOException {
        var repository = git.getRepository();
        var manager = mock(GitRepositoryManager.class);
        when(manager.changedPaths(any(), any(), any()))
                .thenReturn(
                        RepositoryDiff.changedPaths(repository, ObjectId.fromString(base), ObjectId.fromString(head)));
        when(manager.read(any(), any())).thenAnswer(call -> {
            GitRepositoryManager.MirrorRead<?> read = call.getArgument(1);
            return read.apply(repository);
        });
        return ScmCitableTexts.changed(
                        manager,
                        new ReviewRepositoryPreparer.PreparedReview(new RepositoryKey(1, 1), head, base),
                        files)
                .texts();
    }

    private static Git checkout(Path workspace) throws IOException {
        return Git.open(workspace.resolve(SandboxLayout.REPO_MOUNT_RELATIVE).toFile());
    }
}
