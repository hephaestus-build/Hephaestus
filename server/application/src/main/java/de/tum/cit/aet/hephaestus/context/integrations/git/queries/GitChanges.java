package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.ChangePage;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureContributors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.GitOperationException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCloneUrl;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitCredentials;
import de.tum.cit.aet.hephaestus.context.integrations.git.sync.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.eclipse.jgit.lib.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The providers cap file lists and omit large patches. Walk the selected pair of Git trees once per inventory. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitChanges {
    private final GitRepositoryManager git;
    private final ActiveConnections connections;
    private final GitCredentials credentials;
    private final ScmCaptureContributors contributors;
    private final GitDiff diff;

    public record Change(
            Receiver receiver,
            IntegrationKind kind,
            long repositoryId,
            String path,
            int number,
            @Nullable String target,
            String head,
            Set<PersonIdentity> writers) {
        RepositoryKey key() {
            return new RepositoryKey(receiver.workspaceId(), repositoryId);
        }
    }

    /**
     * @param earlier for a renamed or copied file, its earlier path with the path that it has now
     */
    private record Inventory(
            Change change,
            ItemParts.Change range,
            boolean whole,
            Set<PersonIdentity> writers,
            List<String> paths,
            GitDiff.Changes changes,
            Map<String, String> earlier) {
        /** A change has two ends. A line of the old side exists only in the base. */
        String version() {
            return range.version();
        }
    }

    private boolean fetch(Change change) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return false;
        var key = change.key();
        long connection = change.receiver().connectionId();
        var source = connections
                .findForRequests(key.workspaceId(), connection)
                .filter(active -> active.kind().equals(change.kind()))
                .orElse(null);
        if (source == null) return false;
        var url = GitCloneUrl.of(source.serverUrl(), change.path()).orElse(null);
        if (url == null) return false;
        var credential = credentials
                .find(key.workspaceId(), connection, change.kind(), url)
                .orElse(null);
        if (credential == null) return false;
        git.ensureRepository(key, url, credential);
        if (!git.commitExists(key, change.head()))
            credentials
                    .reviewHead(change.kind(), change.number())
                    .ifPresent(ref -> git.fetchRemoteCommit(key, url, ref, change.head(), credential));
        return connections.isCurrent(key.workspaceId(), source.fencingToken());
    }

    private @Nullable Inventory inventory(Change change, Address address, ItemParts.@Nullable Change verified) {
        var target = verified == null ? change.target() : verified.base();
        var head = verified == null ? change.head() : verified.head();
        if (target == null || !ObjectId.isId(target) || !ObjectId.isId(head) || !git.isEnabled()) return null;
        if (verified == null) {
            if (address.itemVersion().filter(version -> !head.equals(version)).isPresent()) return null;
        } else if (!verified.version().equals(address.version().orElse(null))) return null;
        var cached = ChangePage.last(Inventory.class);
        if (cached != null
                && cached.change().equals(change)
                && (verified == null ? cached.whole() : !cached.whole() && verified.equals(cached.range())))
            return answers(cached, address);
        var key = change.key();
        if ((!git.isRepositoryCloned(key) || !git.commitExists(key, head) || !git.commitExists(key, target))
                && !fetch(change)) return null;
        var base = verified == null ? git.reviewBase(key, target, head) : verified.base();
        if (base == null) return null;
        var people = contributors.changeAuthors(new PreparedReview(key, head, base));
        if (people.isEmpty()) throw new SecurityException();
        var writers = new HashSet<>(change.writers());
        writers.addAll(people.orElseThrow());
        var result = diff.read(key, base, head, null);
        if (result == GitDiff.Gap.TOO_LARGE) throw new TooLarge();
        if (!(result instanceof GitDiff.Changes files)) return null;
        var paths = files.files().stream().map(GitDiff.File::path).toList();
        var earlier = new HashMap<String, String>();
        for (var entry : files.files()) {
            var previous = entry.previousPath();
            if (previous != null) earlier.putIfAbsent(previous, entry.path());
        }
        // A path that is still in the change names that file, not the file that had the path before.
        paths.forEach(earlier::remove);
        var inventory = new Inventory(
                change,
                new ItemParts.Change(base, head),
                verified == null,
                Set.copyOf(writers),
                paths,
                files,
                Map.copyOf(earlier));
        ChangePage.remember(inventory);
        return answers(inventory, address);
    }

    private static final class TooLarge extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
    }

    /** An address that names another base is not this change. */
    private static @Nullable Inventory answers(Inventory files, Address address) {
        return files.range().answers(address) ? files : null;
    }

    /** One changed file by its path. A whole change is too large to open: list its files with an empty search. */
    public Answer open(Change change, Address address) {
        return open(change, address, null);
    }

    /** The caller has proved that the commit belongs to the reviewed change and that the base is its first parent. */
    public Answer open(Change change, Address address, ItemParts.@Nullable Change verified) {
        if (address.partKey().isEmpty()) return Gap.UNSUPPORTED;
        try {
            var files = inventory(change, address, verified);
            if (files == null) return Gap.UNAVAILABLE;
            return patch(files, address);
        } catch (TooLarge limit) {
            return Gap.TOO_LARGE;
        } catch (SecurityException refused) {
            return Gap.REFUSED;
        } catch (GitOperationException missing) {
            return Gap.UNAVAILABLE;
        }
    }

    private Answer patch(Inventory files, Address address) {
        var asked = address.partKey().orElseThrow();
        var path = files.earlier().getOrDefault(asked, asked);
        var selected = diff.open(files.changes(), path);
        if (selected == GitDiff.Gap.TOO_LARGE) return Gap.TOO_LARGE;
        if (!(selected instanceof GitDiff.Changes change)) return Gap.UNAVAILABLE;
        var entry = change.files().getFirst();
        var fields = new HashMap<String, String>();
        fields.put("status", entry.status().toLowerCase(Locale.ROOT));
        if (entry.previousPath() != null) fields.put("previousPath", entry.previousPath());
        if (entry.binary()) fields.put("binary", "true");
        fields.put("additions", Integer.toString(entry.additions()));
        fields.put("deletions", Integer.toString(entry.deletions()));
        fields.put("merge", Boolean.toString(change.merge()));
        var patch = entry.patch();
        var part = new ItemContent.Part(
                        PartType.CHANGED_FILE,
                        path,
                        files.version(),
                        ItemContent.Format.CODE,
                        patch == null ? "" : patch)
                .fields(fields);
        return new Content(
                new ItemContent(address.item(), files.range().head(), List.of(part)),
                files.writers(),
                Optional.empty());
    }

    /** Each changed file whose path or patch has the text, with the first line that has it. */
    public Candidates search(Change change, Search query) {
        return search(change, query, null);
    }

    /** The same proof as for {@link #open(Change, Address, ItemParts.Change)} applies to each returned path. */
    public Candidates search(Change change, Search query, ItemParts.@Nullable Change verified) {
        var root = query.root();
        try {
            var files = inventory(change, root, verified);
            if (files == null) return gap(Gap.UNAVAILABLE);
            int offset = query.page().offset();
            if (offset > files.paths().size() || (offset != 0 && root.version().isEmpty())) return gap(Gap.INCOMPLETE);
            var results = new ArrayList<Address>();
            boolean left = false;
            var text = query.text().toLowerCase(Locale.ROOT);
            var only = root.partKey().map(key -> files.earlier().getOrDefault(key, key));
            while (offset < files.paths().size()
                    && results.size() < query.page().limit()) {
                String path = files.paths().get(offset++);
                if (only.filter(key -> !key.equals(path)).isPresent()) continue;
                if (!Address.fits(path)) {
                    left = true;
                    continue;
                }
                var address = root.part(PartType.CHANGED_FILE, path).at(files.version());
                if (text.isEmpty()) {
                    results.add(address);
                    continue;
                }
                var answer = patch(files, address);
                if (answer instanceof Gap reason) return gap(reason);
                var content = (Content) answer;
                var found = content.value().parts().getFirst().find(query.text());
                if (found.isPresent()) results.add(address.at(found.get()));
                else if (path.toLowerCase(Locale.ROOT).contains(text)) results.add(address);
            }
            if (offset < files.paths().size())
                return new Candidates(
                        results,
                        Optional.of(Gap.INCOMPLETE),
                        Optional.of(new Page(offset, query.page().limit())),
                        Optional.empty());
            // A path that is too long for a key is left out, so the list does not prove that no other file changed.
            if (left) return new Candidates(results, Optional.of(Gap.INCOMPLETE), Optional.empty(), Optional.empty());
            return new Candidates(
                    results,
                    Optional.empty(),
                    Optional.empty(),
                    Optional.of(root.version().orElse(change.head())));
        } catch (TooLarge limit) {
            return gap(Gap.TOO_LARGE);
        } catch (SecurityException refused) {
            return gap(Gap.REFUSED);
        } catch (GitOperationException missing) {
            return gap(Gap.UNAVAILABLE);
        }
    }

    private static Candidates gap(Gap gap) {
        return Candidates.gap(gap);
    }
}
