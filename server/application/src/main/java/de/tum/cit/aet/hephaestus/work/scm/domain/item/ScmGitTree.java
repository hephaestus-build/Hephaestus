package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.platform.cache.CacheLoads;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ScmGitTree {
    /** One file is read for a search and dropped again. */
    static final int MAX_READ_BYTES = 32 * 1024 * 1024;

    private final GitRepositoryManager git;
    // Git objects are immutable. Callers still authorize repository access before each lookup.
    private final AsyncCache<PinnedTree, List<SourceOperations.TreeFile>> listings = Caffeine.newBuilder()
            .maximumWeight(200_000)
            .weigher((PinnedTree key, List<SourceOperations.TreeFile> value) -> Math.max(1, value.size()))
            .expireAfterAccess(Duration.ofHours(2))
            .buildAsync();

    private record PinnedTree(RepositoryKey repository, String commit) {}

    /** Every path of {@code commit}. The caller has authorized the repository and fetched the commit. */
    public SourceOperations.Files files(RepositoryKey key, String commit) {
        if (!ObjectId.isId(commit)) throw unavailable("Repository version is not a full Git identity");
        var all = CacheLoads.get(listings, new PinnedTree(key, commit), pinned -> list(key, commit));
        return new SourceOperations.Files() {
            @Override
            public List<SourceOperations.TreeFile> list() {
                return all;
            }

            @Override
            public @Nullable String text(SourceOperations.TreeFile file) {
                return readText(key, file.object());
            }
        };
    }

    private List<SourceOperations.TreeFile> list(RepositoryKey key, String commit) {
        try {
            return Objects.requireNonNull(git.read(key, repository -> {
                List<SourceOperations.TreeFile> files = new ArrayList<>();
                try (RevWalk walk = new RevWalk(repository);
                        TreeWalk tree = new TreeWalk(repository)) {
                    tree.addTree(walk.parseCommit(ObjectId.fromString(commit)).getTree());
                    tree.setRecursive(true);
                    while (tree.next()) {
                        FileMode mode = tree.getFileMode(0);
                        String path = tree.getPathString();
                        if (!mode.equals(FileMode.REGULAR_FILE) && !mode.equals(FileMode.EXECUTABLE_FILE)) {
                            String why = mode.equals(FileMode.SYMLINK) ? "symbolic link" : "submodule";
                            files.add(new SourceOperations.TreeFile(path, why, 0, false, why));
                            continue;
                        }
                        var object = repository.open(tree.getObjectId(0), Constants.OBJ_BLOB);
                        long size = object.getSize();
                        boolean binary;
                        try (var content = object.openStream()) {
                            binary = RawText.isBinary(content.readNBytes(8000));
                        }
                        String why = binary ? "binary file" : size > MAX_READ_BYTES ? "larger than 32 MB" : null;
                        files.add(new SourceOperations.TreeFile(
                                path, tree.getObjectId(0).name(), size, !binary, why));
                    }
                }
                files.sort(Comparator.comparing(SourceOperations.TreeFile::path));
                return List.copyOf(files);
            }));
        } catch (GitRepositoryManager.GitOperationException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "Pinned repository tree is unavailable", e);
        }
    }

    private @Nullable String readText(RepositoryKey key, String object) {
        try {
            byte[] bytes = Objects.requireNonNull(git.read(
                    key,
                    repository -> repository
                            .open(ObjectId.fromString(object), Constants.OBJ_BLOB)
                            .getBytes(MAX_READ_BYTES)));
            String text = new String(bytes, StandardCharsets.UTF_8);
            // A replaced byte would make a quote differ from its source.
            return Arrays.equals(bytes, text.getBytes(StandardCharsets.UTF_8)) ? text : null;
        } catch (GitRepositoryManager.GitOperationException e) {
            throw new ItemCaptureException(
                    ItemCaptureCode.VERSION_UNAVAILABLE, "Pinned file content is unavailable", e);
        }
    }

    private static ItemCaptureException unavailable(String message) {
        return new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, message);
    }
}
