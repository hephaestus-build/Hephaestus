package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes.Position;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Subject;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Diff;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Diffs;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.ProviderReadFailure;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public class GitLabDiffs {
    private static final int PAGE = 100;
    private static final int MAX_FILES = 1000;
    private final ConnectionClients clients;

    GitLabDiffs(@Lazy ConnectionClients clients) {
        this.clients = clients;
    }

    record Merge(Receiver receiver, Subject subject, long nativeId, String sha, Set<PersonIdentity> writers) {}
    private record Batch(Merge merge, int start, List<Diff> files, int total) {}

    // Search and the following opens share one verified page only while this delivery is on the stack.
    private static final ScopedValue<List<Batch>> CURRENT = ScopedValue.newInstance();

    public static void duringDelivery(Runnable action) {
        ScopedValue.where(CURRENT, new ArrayList<Batch>(1)).run(action);
    }

    private Batch page(Merge merge, int offset) {
        int start = offset - offset % PAGE;
        if (CURRENT.isBound() && !CURRENT.get().isEmpty()) {
            var last = CURRENT.get().getFirst();
            if (last.merge().equals(merge) && last.start() == start) return last;
        }
        var client = clients.open(merge.receiver());
        var before = client.send(GitLabWorkRequests.REVISION, merge.subject());
        var refs = before.refs();
        if (!before.matches(merge.subject(), merge.nativeId()) || !merge.sha().equals(before.sha())
                || refs == null || !merge.sha().equals(refs.head()) || refs.base() == null || refs.start() == null)
            throw new Unread(Gap.UNAVAILABLE);
        if (offset >= MAX_FILES) throw new Unread(Gap.TOO_LARGE);
        int total = count(before);
        var files = files(client, merge.subject(), before, start, total);
        var batch = new Batch(merge, start, files, total);
        if (CURRENT.isBound()) {
            CURRENT.get().clear();
            CURRENT.get().add(batch);
        }
        return batch;
    }

    private static int count(Revision revision) {
        // GitLab caps changes_count at "1000+". A capped count cannot certify the last page.
        String count = revision.count();
        if (count == null || !count.matches("[0-9]{1,4}\\+?")) throw new Unread(Gap.INCOMPLETE);
        return count.endsWith("+") ? MAX_FILES + 1 : Integer.parseInt(count);
    }

    private static List<Diff> files(ReadClient client, Subject subject, Revision before, int start, int total) {
        int expected = Math.max(0, Math.min(PAGE, total - start));
        var request = new Diffs(subject, start / PAGE + 1);
        // The count can arrive before GitLab has made the page available. Retry only on the same revision.
        for (int attempt = 0; attempt < 2; attempt++) {
            var files = client.send(GitLabWorkRequests.DIFFS, request);
            if (!before.equals(client.send(GitLabWorkRequests.REVISION, subject))) throw new Unread(Gap.INCOMPLETE);
            if (files.size() != expected) continue;
            var paths = new HashSet<String>();
            for (var file : files)
                if (file.path() == null || file.path().isBlank() || !paths.add(file.path()))
                    throw new Unread(Gap.INCOMPLETE);
            return files;
        }
        throw new Unread(Gap.INCOMPLETE);
    }

    private static final class Unread extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;
        private final Gap gap;
        Unread(Gap gap) {
            this.gap = gap;
        }
    }

    private static Gap failure(RuntimeException failure) {
        if (failure instanceof Unread unread) return unread.gap;
        return ProviderReadFailure.gap(failure);
    }

    Candidates search(Merge merge, Search search) {
        var root = search.root();
        var result = new ArrayList<Address>();
        try {
            int offset = search.page().offset();
            var batch = page(merge, offset);
            String text = search.text().toLowerCase(Locale.ROOT);
            while (offset < batch.start() + batch.files().size() && result.size() < search.page().limit()) {
                var file = batch.files().get(offset++ - batch.start());
                if (root.member().filter(member -> !member.equals(file.path())).isPresent()) continue;
                if (file.path().toLowerCase(Locale.ROOT).contains(text)
                        || (file.diff() != null && file.diff().toLowerCase(Locale.ROOT).contains(text)))
                    result.add(new Address(root.kind(), root.item(), root.part(), Optional.of(file.path()),
                            Optional.of(merge.sha())));
            }
            if (offset < batch.total() && offset < MAX_FILES)
                return new Candidates(result, Optional.of(Gap.INCOMPLETE),
                        Optional.of(new Page(offset, search.page().limit())), Optional.empty());
            if (batch.total() > MAX_FILES) throw new Unread(Gap.TOO_LARGE);
            if ((search.page().offset() != 0 && (root.version().isEmpty() || !text.isEmpty())) || (!text.isEmpty() && batch.files().stream().anyMatch(f -> !complete(f))))
                throw new Unread(Gap.INCOMPLETE);
            return new Candidates(result, Optional.empty(), Optional.empty(), Optional.of(merge.sha()));
        } catch (RuntimeException failure) {
            return new Candidates(result, Optional.of(failure(failure)), Optional.empty(), Optional.empty());
        }
    }

    static Optional<Position> position(ReadClient client, GitLabSelection.Work work, String revision, String place) {
        int split = place.lastIndexOf("#L");
        var subject = work.subject();
        if (!subject.mergeRequest() || split <= 0 || !place.substring(split + 2).matches("[1-9][0-9]{0,8}"))
            return Optional.empty();
        var before = client.send(GitLabWorkRequests.REVISION, subject);
        var refs = before.refs();
        if (!before.matches(subject, work.nativeId()) || before.locked() || !revision.equals(before.sha())
                || refs == null || !revision.equals(refs.head()) || refs.base() == null || refs.start() == null)
            return Optional.empty();
        var path = place.substring(0, split);
        int line = Integer.parseInt(place.substring(split + 2));
        try {
            int total = count(before);
            for (int offset = 0; offset < Math.min(total, MAX_FILES); offset += PAGE) {
                for (var file : files(client, subject, before, offset, total)) {
                    if (!path.equals(file.path())) continue;
                    if (!complete(file) || file.oldPath() == null || file.oldPath().isBlank()) return Optional.empty();
                    return Optional.of(new Position(refs.base(), refs.start(), revision, file.oldPath(), path, line));
                }
            }
        } catch (Unread incomplete) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static boolean complete(Diff file) {
        return !file.collapsed() && !file.tooLarge() && file.diff() != null && !file.diff().isBlank();
    }

    Answer open(Merge merge, Address address) {
        if (address.member().isEmpty()) return Gap.UNSUPPORTED;
        var path = address.member().orElseThrow();
        try {
            if (CURRENT.isBound() && !CURRENT.get().isEmpty()) {
                var last = CURRENT.get().getFirst();
                if (last.merge().equals(merge))
                    for (var file : last.files())
                        if (path.equals(file.path())) return content(merge, address, file);
            }
            for (int offset = 0; offset < MAX_FILES; offset += PAGE) {
                var batch = page(merge, offset);
                for (var file : batch.files())
                    if (path.equals(file.path())) return content(merge, address, file);
                if (offset + PAGE >= batch.total()) return Gap.UNAVAILABLE;
            }
            return Gap.TOO_LARGE;
        } catch (RuntimeException failure) {
            return failure(failure);
        }
    }

    private static Content content(Merge merge, Address address, Diff file) {
        var part = new ItemContent.Part(file.path(), ItemContent.Kind.CODE,
                file.diff() == null ? "" : file.diff(), List.of());
        return new Content(new ItemContent(address.item(), merge.sha(), List.of(part)), merge.writers(),
                complete(file) ? Optional.empty() : Optional.of(Gap.INCOMPLETE));
    }
}
