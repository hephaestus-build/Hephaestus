package de.tum.cit.aet.hephaestus.work.integrations.github;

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
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.File;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Files;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnServerRole
public class GitHubChanges {
    private static final int PAGE = 100;
    private static final int MAX_FILES = 3000;
    private final ConnectionClients clients;

    GitHubChanges(@Lazy ConnectionClients clients) {
        this.clients = clients;
    }

    record Pull(Receiver receiver, Conversation conversation, String node, String sha, Set<PersonIdentity> writers) {}

    private record Batch(Pull pull, int start, List<File> files, int total) {}

    // Search and the following opens share one verified page only while this delivery is on the stack.
    private static final ScopedValue<List<Batch>> CURRENT = ScopedValue.newInstance();

    public static void duringDelivery(Runnable action) {
        ScopedValue.where(CURRENT, new ArrayList<Batch>(1)).run(action);
    }

    private Batch page(Pull pull, int offset) {
        int start = offset - offset % PAGE;
        if (CURRENT.isBound() && !CURRENT.get().isEmpty()) {
            var last = CURRENT.get().getFirst();
            if (last.pull().equals(pull) && last.start() == start) return last;
        }
        var client = clients.open(pull.receiver());
        var before = client.send(GitHubWorkRequests.REVISION, pull.conversation());
        if (!pull.node().equals(before.node())
                || !before.version(true).equals(Optional.of(pull.sha()))
                || before.base() == null
                || before.base().sha() == null
                || before.files() == null
                || before.files() < 0) throw new Unread(Gap.UNAVAILABLE);
        int total = before.files();
        if (offset >= MAX_FILES) throw new Unread(Gap.TOO_LARGE);
        var files = client.send(GitHubWorkRequests.FILES, new Files(pull.conversation(), start / PAGE + 1));
        var after = client.send(GitHubWorkRequests.REVISION, pull.conversation());
        if (!before.equals(after) || files.size() != Math.max(0, Math.min(PAGE, total - start)))
            throw new Unread(Gap.INCOMPLETE);
        var paths = new HashSet<String>();
        for (var file : files)
            if (file.filename() == null || file.filename().isBlank() || !paths.add(file.filename()))
                throw new Unread(Gap.INCOMPLETE);
        var batch = new Batch(pull, start, files, total);
        if (CURRENT.isBound()) {
            CURRENT.get().clear();
            CURRENT.get().add(batch);
        }
        return batch;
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
        if (failure instanceof SecurityException
                || failure instanceof WebClientResponseException.Forbidden
                || failure instanceof WebClientResponseException.Unauthorized) return Gap.REFUSED;
        return Gap.UNAVAILABLE;
    }

    Candidates search(Pull pull, Search search) {
        var root = search.root();
        var result = new ArrayList<Address>();
        try {
            int offset = search.page().offset();
            var batch = page(pull, offset);
            String text = search.text().toLowerCase(Locale.ROOT);
            while (offset < batch.start() + batch.files().size()
                    && result.size() < search.page().limit()) {
                var file = batch.files().get(offset++ - batch.start());
                if (root.member()
                        .filter(member -> !member.equals(file.filename()))
                        .isPresent()) continue;
                if (file.filename().toLowerCase(Locale.ROOT).contains(text)
                        || (file.patch() != null
                                && file.patch().toLowerCase(Locale.ROOT).contains(text)))
                    result.add(new Address(
                            root.kind(),
                            root.item(),
                            root.part(),
                            Optional.of(file.filename()),
                            Optional.of(pull.sha())));
            }
            if (offset < batch.total() && offset < MAX_FILES)
                return new Candidates(
                        result,
                        Optional.of(Gap.INCOMPLETE),
                        Optional.of(new Page(offset, search.page().limit())),
                        Optional.empty());
            if (batch.total() > MAX_FILES) throw new Unread(Gap.TOO_LARGE);
            if ((search.page().offset() != 0 && (root.version().isEmpty() || !text.isEmpty()))
                    || (!text.isEmpty() && batch.files().stream().anyMatch(f -> !complete(f))))
                throw new Unread(Gap.INCOMPLETE);
            return new Candidates(result, Optional.empty(), Optional.empty(), Optional.of(pull.sha()));
        } catch (RuntimeException failure) {
            return new Candidates(result, Optional.of(failure(failure)), Optional.empty(), Optional.empty());
        }
    }

    private static boolean complete(File file) {
        if (file.patch() == null || file.patch().isBlank()) return false;
        long added = file.patch().lines().filter(line -> line.startsWith("+")).count();
        long removed = file.patch().lines().filter(line -> line.startsWith("-")).count();
        return added == file.additions() && removed == file.deletions();
    }

    Answer open(Pull pull, Address address) {
        if (address.member().isEmpty()) return Gap.UNSUPPORTED;
        var path = address.member().orElseThrow();
        try {
            if (CURRENT.isBound() && !CURRENT.get().isEmpty()) {
                var last = CURRENT.get().getFirst();
                if (last.pull().equals(pull))
                    for (var file : last.files()) if (path.equals(file.filename())) return content(pull, address, file);
            }
            for (int offset = 0; offset < MAX_FILES; offset += PAGE) {
                var batch = page(pull, offset);
                for (var file : batch.files()) if (path.equals(file.filename())) return content(pull, address, file);
                if (offset + PAGE >= batch.total()) return Gap.UNAVAILABLE;
            }
            return Gap.TOO_LARGE;
        } catch (RuntimeException failure) {
            return failure(failure);
        }
    }

    private static Content content(Pull pull, Address address, File file) {
        var part = new ItemContent.Part(
                file.filename(), ItemContent.Kind.CODE, file.patch() == null ? "" : file.patch(), List.of());
        return new Content(
                new ItemContent(address.item(), pull.sha(), List.of(part)),
                pull.writers(),
                complete(file) ? Optional.empty() : Optional.of(Gap.INCOMPLETE));
    }
}
