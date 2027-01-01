package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSelection.Work;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** A GitLab note belongs to a discussion on this selected issue or merge request. */
@Component
@ConditionalOnServerRole
class GitLabDiscussionReads {
    private final ConnectionClients clients;
    private final Removals removals;

    GitLabDiscussionReads(@Lazy ConnectionClients clients, Removals removals) {
        this.clients = clients;
        this.removals = removals;
    }

    private record Entry(String member, String version, ItemContent.Part part, PersonIdentity writer) {}

    private List<Entry> read(Work work, Address address) {
        var client = clients.open(work.receiver());
        var subject = work.subject();
        var before = client.send(GitLabWorkRequests.REVISION, subject);
        if (!before.matches(subject, work.nativeId())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        var result = new ArrayList<Entry>();
        for (var discussion : client.send(GitLabNotes.DISCUSSIONS, subject)) {
            if (!discussion.visible(work.nativeId())) continue;
            for (var note : discussion.notes()) {
                String member = note.location(discussion.id()).object();
                if (address.member().filter(m -> !member.equals(m)).isPresent() || note.body() == null) continue;
                String author = Long.toString(note.author().id());
                if (removals.isRemoved(server, author, null)) continue;
                var version = new CanonicalDigest().add(Long.toString(work.nativeId())).add(discussion.id())
                        .add(member).add(author).add(note.body()).hex();
                result.add(new Entry(member, version, new ItemContent.Part(member, ItemContent.Kind.TEXT,
                        note.body(), List.of()), new PersonIdentity(server, author, null)));
            }
        }
        if (!before.equals(client.send(GitLabWorkRequests.REVISION, subject))) return List.of();
        return result;
    }

    Answer open(Work work, Address address) {
        if (address.member().isEmpty()) return Gap.UNSUPPORTED;
        try {
            var matches = read(work, address);
            if (matches.size() != 1) return Gap.UNAVAILABLE;
            var entry = matches.getFirst();
            if (address.version().filter(v -> !entry.version().equals(v)).isPresent()) return Gap.UNAVAILABLE;
            return new Content(new ItemContent(work.id(), entry.version(), List.of(entry.part())),
                    Set.of(entry.writer()), Optional.empty());
        } catch (RuntimeException failure) {
            return gap(failure);
        }
    }

    private static Gap gap(RuntimeException failure) {
        return failure instanceof SecurityException || failure instanceof WebClientResponseException.Forbidden
                || failure instanceof WebClientResponseException.Unauthorized ? Gap.REFUSED : Gap.UNAVAILABLE;
    }

    Candidates search(Work work, Search search) {
        var root = search.root();
        var page = search.page();
        try {
            String text = search.text().toLowerCase(Locale.ROOT);
            var results = read(work, root).stream()
                    .filter(entry -> root.version().map(entry.version()::equals).orElse(true))
                    .filter(entry -> entry.part().content().toLowerCase(Locale.ROOT).contains(text))
                    .skip(page.offset()).limit(page.limit() + 1L)
                    .map(entry -> new Address(work.kind(), work.id(), "discussion", Optional.of(entry.member()),
                            Optional.of(entry.version()))).toList();
            var next = results.size() <= page.limit() ? Optional.<Page>empty()
                    : Optional.of(new Page(page.offset() + page.limit(), page.limit()));
            return new Candidates(results.stream().limit(page.limit()).toList(), Optional.of(Gap.INCOMPLETE),
                    next, Optional.empty());
        } catch (RuntimeException failure) {
            return new Candidates(List.of(), Optional.of(gap(failure)), Optional.empty(), Optional.empty());
        }
    }
}
