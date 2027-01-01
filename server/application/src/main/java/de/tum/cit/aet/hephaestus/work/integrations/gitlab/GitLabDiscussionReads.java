package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabNotes;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.ItemMembers;
import de.tum.cit.aet.hephaestus.work.ItemMembers.Member;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSelection.Work;
import java.util.ArrayList;
import java.util.List;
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
    private final GitLabSelection selection;

    GitLabDiscussionReads(@Lazy ConnectionClients clients, Removals removals, GitLabSelection selection) {
        this.selection = selection;
        this.clients = clients;
        this.removals = removals;
    }

    private ItemMembers read(Work work, Address address) {
        var times = selection.times(work);
        var client = clients.open(work.receiver());
        var subject = work.subject();
        var before = client.send(GitLabWorkRequests.REVISION, subject);
        if (!before.matches(subject, work.nativeId())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        // The bound client returns only after reading the last page, or throws on a failed listing.
        var result = new ArrayList<Member>();
        boolean incomplete = false;
        for (var discussion : client.send(GitLabNotes.DISCUSSIONS, subject)) {
            if (!discussion.visible(work.nativeId())) {
                // A purely internal or system thread is outside the shared discussion.
                if (discussion.notes().isEmpty()
                        || discussion.notes().stream().anyMatch(n -> !n.internal() && !n.system())) incomplete = true;
                continue;
            }
            for (var note : discussion.notes()) {
                String member = note.location(discussion.id()).object();
                if (address.member().filter(m -> !member.equals(m)).isPresent()) continue;
                if (note.body() == null) {
                    incomplete = true;
                    continue;
                }
                String author = Long.toString(note.author().id());
                if (removals.isRemoved(server, author, null)) continue;
                var writer = new PersonIdentity(server, author, null);
                var fields = new ArrayList<ItemContent.Part>();
                Member.field(fields, "thread", discussion.id());
                Member.field(fields, "author", author);
                if (!work.writers().isEmpty())
                    Member.field(fields, "byAuthor", work.writers().contains(writer));
                var dates = times.get(member);
                if (dates != null) {
                    Member.field(fields, "createdAt", dates.createdAt());
                    Member.field(fields, "resolvedAt", dates.resolvedAt());
                }
                Member.field(fields, "body", note.body());
                result.add(new Member(member, fields, Set.of(writer))
                        .authored(writer, dates == null ? null : dates.createdAt()));
            }
        }
        if (!before.equals(client.send(GitLabWorkRequests.REVISION, subject)))
            throw new IllegalStateException("The selected work changed");
        return new ItemMembers(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
    }

    Answer open(Work work, Address address) {
        try {
            return read(work, address).open(address);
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
        try {
            return read(work, search.root()).search(search);
        } catch (RuntimeException failure) {
            return new Candidates(List.of(), Optional.of(gap(failure)), Optional.empty(), Optional.empty());
        }
    }
}
