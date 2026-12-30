package de.tum.cit.aet.hephaestus.work.provider.github;

import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource.DIFF;

import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.eclipse.jgit.diff.DiffEntry;
import org.eclipse.jgit.patch.FileHeader;
import org.eclipse.jgit.patch.Patch;
import tools.jackson.databind.ObjectMapper;

final class GitHubChange {
    static final Section UNAVAILABLE = new Section("change", "unavailable", List.of(), List.of());

    private GitHubChange() {}

    static List<Section> sections(GitHubActivity.Snapshot current, CaptureContribution capture, ObjectMapper mapper) {
        var range = ScmVersion.parse(current.version()).orElseThrow();
        var bytes = capture.files().get(PullRequestContentSource.CHANGE_FILE);
        if (bytes == null
                || capture.stateOverrides().containsKey(DIFF)
                || !(range.base() + ":" + range.head())
                        .equals(capture.immutableIdentities().get(DIFF))) return List.of(UNAVAILABLE);
        var change = mapper.readTree(bytes);
        // The target tip identifies the pin. The captured merge base identifies the old text.
        var base = change.path("base_sha").asString("");
        var head = range.head();
        if (!base.matches("[0-9a-f]{40}|[0-9a-f]{64}")
                || !head.equals(change.path("head_sha").asString(""))
                || !change.path("diff").isString()
                || !change.path("changed_paths").isArray()) return List.of(UNAVAILABLE);
        Set<String> expected = new HashSet<>();
        for (var path : change.path("changed_paths")) {
            if (!path.isString() || !expected.add(path.asString())) return List.of(UNAVAILABLE);
        }
        byte[] raw = change.path("diff").asString().getBytes(StandardCharsets.UTF_8);
        var patch = new Patch();
        patch.parse(raw, 0, raw.length);
        if (!patch.getErrors().isEmpty()) return List.of(UNAVAILABLE);
        Set<String> touched = new HashSet<>();
        List<Entry> patches = new ArrayList<>();
        List<Entry> files = new ArrayList<>();
        boolean complete = capture.completeness().get(DIFF) == SourceCompleteness.COMPLETE
                && capture.captureLimitations().getOrDefault(DIFF, List.of()).isEmpty();
        for (var file : patch.getFiles()) {
            boolean deleted = file.getChangeType() == DiffEntry.ChangeType.DELETE;
            if (file.getChangeType() != DiffEntry.ChangeType.ADD) touched.add(file.getOldPath());
            if (!deleted) touched.add(file.getNewPath());
            if (file.getPatchType() != FileHeader.PatchType.UNIFIED) {
                complete = false;
                continue;
            }
            String text = new String(
                    raw, file.getStartOffset(), file.getEndOffset() - file.getStartOffset(), StandardCharsets.UTF_8);
            patches.add(entry(
                    current,
                    "change",
                    deleted ? file.getOldPath() : file.getNewPath(),
                    text,
                    deleted ? base : head,
                    base,
                    deleted ? CitationSide.OLD : CitationSide.NEW));
        }
        if (!expected.equals(touched)) return List.of(UNAVAILABLE);
        for (var text : capture.citableTexts()) {
            if (!text.source().equals(DIFF.value()) || text.side() != CitationSide.NEW || !head.equals(text.commit()))
                continue;
            var content = capture.files().get(text.stagedPath());
            if (!expected.contains(text.path())
                    || content == null
                    || !ScmVersion.contentHash(content).equals(text.sha256())) return List.of(UNAVAILABLE);
            files.add(entry(
                    current,
                    "repository",
                    text.path(),
                    new String(content, StandardCharsets.UTF_8),
                    head,
                    base,
                    CitationSide.NEW));
        }
        var section = complete
                ? new Section("change", "complete", patches, List.of())
                : new Section("change", "partial", patches, List.of("INCOMPLETE"));
        return List.of(section, new Section("repository", "partial", files, List.of("CHANGED_FILES_ONLY")));
    }

    private static Entry entry(
            GitHubActivity.Snapshot current,
            String scope,
            String path,
            String text,
            String revision,
            String base,
            CitationSide side) {
        var source = ScmVersion.ofContentDigest(
                        current.connectionEpoch(),
                        current.grant().dependency(),
                        scope,
                        path,
                        revision,
                        base,
                        side.name(),
                        text)
                .value();
        return new Entry(source, revision, path, text, null, base, null, List.of(), DIFF, side);
    }
}
