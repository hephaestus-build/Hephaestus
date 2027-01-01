package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Messages;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderReadFailure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Work;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** A GitLab note belongs to a discussion on this selected issue or merge request. */
@Slf4j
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

    /** A note or a push during the read changes the work. Then the list can miss a message that is still there. */
    private ItemMembers read(Work work, Address address) {
        for (int attempt = 0; attempt < ProviderReadFailure.READS_OF_CHANGING_WORK; attempt++) {
            var read = readOnce(work, address);
            if (read.isPresent()) return read.orElseThrow();
        }
        throw ProviderReadFailure.keptChanging();
    }

    private Optional<ItemMembers> readOnce(Work work, Address address) {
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
                member(work, server, discussion.id(), note, member, times.get(member))
                        .ifPresent(result::add);
            }
        }
        if (!before.equals(client.send(GitLabWorkRequests.REVISION, subject))) return Optional.empty();
        return Optional.of(new ItemMembers(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty()));
    }

    private Optional<Member> member(
            Work work,
            long server,
            String thread,
            GitLabNotes.Note note,
            String member,
            GitLabSelection.@Nullable Times dates) {
        String author = Long.toString(note.author().id());
        if (removals.isRemoved(server, author, null)) return Optional.empty();
        CapturedReferences.include(
                dates != null && dates.onCode()
                        ? DiscussionEntries.Kind.INLINE_COMMENT
                        : DiscussionEntries.Kind.ISSUE_COMMENT,
                note.id());
        var writer = new PersonIdentity(server, author, null);
        var fields = new ArrayList<ItemContent.Part>();
        Member.field(fields, "thread", thread);
        if (!work.writers().isEmpty())
            Member.field(fields, "byAuthor", work.writers().contains(writer));
        // The reply may already be visible before the mirror has its timestamps.
        var created = note.createdAt() == null && dates != null ? dates.createdAt() : note.createdAt();
        Member.field(fields, "createdAt", created);
        if (dates != null) Member.field(fields, "resolvedAt", dates.resolvedAt());
        Member.field(fields, "body", note.body());
        return Optional.of(new Member(member, fields, Set.of(writer)).authored(writer, created));
    }

    Optional<Address> pin(Work work, long server, GitLabNotes.Discussion discussion, GitLabNotes.Note note) {
        if (!discussion.visible(work.nativeId()) || !discussion.notes().contains(note) || note.body() == null)
            return Optional.empty();
        var key = note.location(discussion.id()).object();
        var address = new Address(work.kind(), work.id(), "discussion", Optional.of(key), Optional.empty());
        var value = member(
                work, server, discussion.id(), note, key, selection.times(work).get(key));
        if (value.isEmpty()) return Optional.empty();
        var opened = new ItemMembers(List.of(value.orElseThrow()), Optional.empty()).open(address);
        return opened instanceof Content content
                ? Optional.of(address.at(content.value().version()))
                : Optional.empty();
    }

    Optional<Messages> messages(Work work, Address address) {
        try {
            return Optional.of(read(work, address).discussion(address.item(), key -> key, _ -> false));
        } catch (RuntimeException failure) {
            log.debug(
                    "Could not read the discussion: error={}",
                    failure.getClass().getSimpleName());
            ProviderReadFailure.throwIfAway(failure);
            return Optional.empty();
        }
    }

    Answer open(Work work, Address address) {
        try {
            return read(work, address).open(address);
        } catch (RuntimeException failure) {
            ProviderReadFailure.throwIfAway(failure);
            return gap(failure);
        }
    }

    private static Gap gap(RuntimeException failure) {
        log.debug(
                "Could not read the GitLab discussion: error={}",
                failure.getClass().getSimpleName());
        return ProviderReadFailure.gap(failure);
    }

    Candidates search(Work work, Search search) {
        try {
            return read(work, search.root()).search(search);
        } catch (RuntimeException failure) {
            return new Candidates(List.of(), Optional.of(gap(failure)), Optional.empty(), Optional.empty());
        }
    }
}
