package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Image;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.ImageRead;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.FileMode;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.springframework.stereotype.Component;

/** Read the tree of the authorized change. A user-supplied revision cannot select another object in the mirror. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitFiles {
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final GitRepositoryManager git;

    public record Tree(RepositoryKey key, String head, Set<PersonIdentity> writers) {
        boolean matches(Address address) {
            return ObjectId.isId(head)
                    && address.itemVersion().map(head::equals).orElse(true);
        }
    }

    private static boolean file(TreeWalk walk) {
        var mode = walk.getFileMode(0);
        return mode.equals(FileMode.REGULAR_FILE) || mode.equals(FileMode.EXECUTABLE_FILE);
    }

    private static boolean image(byte[] bytes) {
        return (bytes.length >= 8
                        && bytes[0] == (byte) 0x89
                        && bytes[1] == 'P'
                        && bytes[2] == 'N'
                        && bytes[3] == 'G'
                        && bytes[4] == 13
                        && bytes[5] == 10
                        && bytes[6] == 26
                        && bytes[7] == 10)
                || (bytes.length >= 3 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff);
    }

    /** The path is looked up again at the opened commit. No redirect, checkout or external URL is involved. */
    public ImageRead image(Tree tree, Address address) {
        if (address.version().isEmpty() || address.partKey().isEmpty()) return Gap.UNSUPPORTED;
        if (!tree.matches(address) || !git.isEnabled()) return Gap.UNAVAILABLE;
        var path = address.partKey().orElseThrow();
        try {
            return Objects.requireNonNull(git.<ImageRead>read(tree.key(), repo -> {
                try (var revisions = new RevWalk(repo);
                        var entry = TreeWalk.forPath(
                                repo,
                                path,
                                revisions
                                        .parseCommit(ObjectId.fromString(tree.head()))
                                        .getTree())) {
                    if (entry == null || !path.equals(entry.getPathString())) return Gap.UNAVAILABLE;
                    if (!file(entry)) return Gap.UNSUPPORTED;
                    var blob = repo.open(entry.getObjectId(0), Constants.OBJ_BLOB);
                    if (blob.getSize() > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
                    var bytes = blob.getBytes(ItemParts.MAX_IMAGE_BYTES);
                    if (!image(bytes)) return Gap.UNSUPPORTED;
                    return new Image(bytes);
                }
            }));
        } catch (GitOperationException failure) {
            return Gap.UNAVAILABLE;
        }
    }

    /** One file by its path. A whole repository is too large to open: search it, or list it with an empty search. */
    public Answer open(Tree tree, Address address) {
        if (address.partKey().isEmpty()) return Gap.UNSUPPORTED;
        if (!tree.matches(address) || !git.isEnabled()) return Gap.UNAVAILABLE;
        var path = address.partKey().orElseThrow();
        try {
            return Objects.requireNonNull(git.<Answer>read(tree.key(), repo -> {
                try (var revisions = new RevWalk(repo);
                        var entry = TreeWalk.forPath(
                                repo,
                                path,
                                revisions
                                        .parseCommit(ObjectId.fromString(tree.head()))
                                        .getTree())) {
                    if (entry == null || !path.equals(entry.getPathString())) return Gap.UNAVAILABLE;
                    if (!file(entry)) return Gap.UNSUPPORTED;
                    var blob = repo.open(entry.getObjectId(0), Constants.OBJ_BLOB);
                    if (blob.getSize() > MAX_BYTES) return Gap.TOO_LARGE;
                    try (var input = blob.openStream()) {
                        if (image(input.readNBytes(8))) {
                            if (blob.getSize() > ItemParts.MAX_IMAGE_BYTES) return Gap.TOO_LARGE;
                            var part = new ItemContent.Part(
                                    PartType.FILE, path, tree.head(), ItemContent.Format.IMAGE, path);
                            return new Content(
                                    new ItemContent(address.item(), tree.head(), List.of(part)),
                                    tree.writers(),
                                    Optional.empty());
                        }
                    }
                    var bytes = blob.getBytes(MAX_BYTES);
                    if (RawText.isBinary(bytes)) return Gap.UNSUPPORTED;
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    if (!Arrays.equals(bytes, text.getBytes(StandardCharsets.UTF_8))) return Gap.UNSUPPORTED;
                    var part = new ItemContent.Part(PartType.FILE, path, tree.head(), ItemContent.Format.CODE, text);
                    return new Content(
                            new ItemContent(address.item(), tree.head(), List.of(part)),
                            tree.writers(),
                            Optional.empty());
                }
            }));
        } catch (GitOperationException failure) {
            return Gap.UNAVAILABLE;
        }
    }

    public Candidates search(Tree tree, Search search) {
        if (tree.matches(search.root()) && git.isEnabled()) {
            try {
                return Objects.requireNonNull(git.read(tree.key(), repo -> scan(repo, tree.head(), search)));
            } catch (GitOperationException failure) {
                return missing();
            }
        }
        return missing();
    }

    private static Candidates missing() {
        return Candidates.gap(Gap.UNAVAILABLE);
    }

    private static Candidates scan(Repository repo, String head, Search search) throws IOException {
        var root = search.root();
        var page = search.page();
        var text = search.text().toLowerCase(Locale.ROOT);
        var found = new ArrayList<Address>();
        var next = Optional.<Page>empty();
        boolean incomplete = page.offset() != 0 && root.version().isEmpty();
        int skip = page.offset();
        int remaining = MAX_BYTES;
        try (var revisions = new RevWalk(repo);
                var entries = new TreeWalk(repo)) {
            entries.addTree(revisions.parseCommit(ObjectId.fromString(head)).getTree());
            entries.setRecursive(true);
            while (entries.next()) {
                var path = entries.getPathString();
                if (root.partKey().filter(key -> !path.equals(key)).isPresent()) continue;
                if (!file(entries)) {
                    incomplete = true;
                    continue;
                }
                var line = Optional.<Location>empty();
                if (!text.isEmpty()) {
                    var blob = repo.open(entries.getObjectId(0), Constants.OBJ_BLOB);
                    boolean named = path.toLowerCase(Locale.ROOT).contains(text);
                    if (blob.getSize() > remaining) {
                        incomplete = true;
                        if (!named) continue;
                    } else {
                        var bytes = blob.getBytes(remaining);
                        remaining -= bytes.length;
                        String content = new String(bytes, StandardCharsets.UTF_8);
                        if (RawText.isBinary(bytes)
                                || !Arrays.equals(bytes, content.getBytes(StandardCharsets.UTF_8))) {
                            incomplete = true;
                            if (!named) continue;
                        } else {
                            line = new ItemContent.Part(PartType.FILE, path, head, ItemContent.Format.CODE, content)
                                    .find(search.text());
                            if (line.isEmpty() && !named) continue;
                        }
                    }
                }
                if (skip > 0) {
                    skip--;
                    continue;
                }
                if (found.size() == page.limit()) {
                    incomplete = true;
                    next = Optional.of(new Page(page.offset() + page.limit(), page.limit()));
                    break;
                }
                if (!Address.fits(path)) {
                    incomplete = true;
                    continue;
                }
                var file = root.part(PartType.FILE, path).at(head);
                found.add(line.map(file::at).orElse(file));
            }
        }
        return new Candidates(
                found,
                incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty(),
                next,
                incomplete ? Optional.empty() : Optional.of(head));
    }
}
