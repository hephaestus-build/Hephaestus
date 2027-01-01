package de.tum.cit.aet.hephaestus.work.integrations.github;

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
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubSelection.Work;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** GitHub assigns review replies and issue comments independent numbers. Match only within the selected item. */
@Component
@ConditionalOnServerRole
class GitHubDiscussion {
    private final ConnectionClients clients;
    private final Removals removals;

    GitHubDiscussion(@Lazy ConnectionClients clients, Removals removals) {
        this.clients = clients;
        this.removals = removals;
    }

    private record Entry(String member, String version, ItemContent.Part part, PersonIdentity writer) {}

    private List<Entry> read(Work work, Address address) {
        var client = clients.open(work.receiver());
        boolean pull = ItemKind.GITHUB_PULL_REQUEST.equals(work.kind());
        var subject = new Conversation(work.repository(), work.number(), pull, Optional.empty());
        var before = client.send(GitHubWorkRequests.REVISION, subject);
        if (!work.node().equals(before.node())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        var result = new ArrayList<Entry>();
        for (boolean review : pull ? List.of(false, true) : List.of(false)) {
            var at = new Conversation(work.repository(), work.number(), review, Optional.empty());
            if (address.member().filter(m -> !m.startsWith(at.prefix())).isPresent()) continue;
            for (var message : client.send(GitHubRequests.MESSAGES, at)) {
                String member = at.prefix() + message.id();
                if (address.member().filter(m -> !member.equals(m)).isPresent()) continue;
                if (message.id() <= 0
                        || message.body() == null
                        || message.user() == null
                        || message.user().id() <= 0) continue;
                String author = Long.toString(message.user().id());
                if (removals.isRemoved(server, author, null)) continue;
                var version = new CanonicalDigest()
                        .add(work.node())
                        .add(member)
                        .add(author)
                        .addNullable(
                                message.parent() == null
                                        ? null
                                        : message.parent().toString())
                        .add(message.body())
                        .hex();
                result.add(new Entry(
                        member,
                        version,
                        new ItemContent.Part(member, ItemContent.Kind.TEXT, message.body(), List.of()),
                        new PersonIdentity(server, author, null)));
            }
        }
        if (!before.equals(client.send(GitHubWorkRequests.REVISION, subject))) return List.of();
        return result;
    }

    Answer open(Work work, Address address) {
        if (address.member().isEmpty()) return Gap.UNSUPPORTED;
        try {
            var matches = read(work, address);
            if (matches.size() != 1) return Gap.UNAVAILABLE;
            var entry = matches.getFirst();
            if (address.version().filter(v -> !entry.version().equals(v)).isPresent()) return Gap.UNAVAILABLE;
            return new Content(
                    new ItemContent(work.id(), entry.version(), List.of(entry.part())),
                    Set.of(entry.writer()),
                    Optional.empty());
        } catch (RuntimeException failure) {
            return gap(failure);
        }
    }

    private static Gap gap(RuntimeException failure) {
        return failure instanceof SecurityException
                        || failure instanceof WebClientResponseException.Forbidden
                        || failure instanceof WebClientResponseException.Unauthorized
                ? Gap.REFUSED
                : Gap.UNAVAILABLE;
    }

    Candidates search(Work work, Search search) {
        var root = search.root();
        var page = search.page();
        try {
            String text = search.text().toLowerCase(Locale.ROOT);
            var results = read(work, root).stream()
                    .filter(entry -> root.version().map(entry.version()::equals).orElse(true))
                    .filter(entry ->
                            entry.part().content().toLowerCase(Locale.ROOT).contains(text))
                    .skip(page.offset())
                    .limit(page.limit() + 1L)
                    .map(entry -> new Address(
                            work.kind(),
                            work.id(),
                            "discussion",
                            Optional.of(entry.member()),
                            Optional.of(entry.version())))
                    .toList();
            var next = results.size() <= page.limit()
                    ? Optional.<Page>empty()
                    : Optional.of(new Page(page.offset() + page.limit(), page.limit()));
            return new Candidates(
                    results.stream().limit(page.limit()).toList(), Optional.of(Gap.INCOMPLETE), next, Optional.empty());
        } catch (RuntimeException failure) {
            return new Candidates(List.of(), Optional.of(gap(failure)), Optional.empty(), Optional.empty());
        }
    }
}
