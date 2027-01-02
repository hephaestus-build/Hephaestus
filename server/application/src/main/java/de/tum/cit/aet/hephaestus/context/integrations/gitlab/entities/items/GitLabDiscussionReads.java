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
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
    private PartList read(Work work, Address address) {
        for (int attempt = 0; attempt < ProviderReadFailure.READS_OF_CHANGING_WORK; attempt++) {
            var read = readOnce(work, address);
            if (read.isPresent()) return read.orElseThrow();
        }
        throw ProviderReadFailure.keptChanging();
    }

    private Optional<PartList> readOnce(Work work, Address address) {
        var times = selection.times(work);
        var client = clients.open(work.receiver());
        var subject = work.subject();
        var before = client.send(GitLabWorkRequests.REVISION, subject);
        if (!before.matches(subject, work.nativeId())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        // The bound client returns only after reading the last page, or throws on a failed listing.
        var result = new ArrayList<ItemContent.Part>();
        boolean incomplete = false;
        for (var discussion : client.send(GitLabNotes.DISCUSSIONS, subject)) {
            if (!discussion.visible(work.nativeId())) {
                // A purely internal or system thread is outside the shared discussion.
                if (discussion.notes().isEmpty()
                        || discussion.notes().stream().anyMatch(n -> !n.internal() && !n.system())) incomplete = true;
                continue;
            }
            if (address.is(PartType.THREAD)) {
                if (address.partKey()
                        .filter(asked -> !asked.equals(discussion.id()))
                        .isEmpty()) thread(work, server, discussion, times).ifPresent(result::add);
                continue;
            }
            for (var note : discussion.notes()) {
                String member = note.location(discussion.id()).object();
                if (address.partKey().filter(m -> !member.equals(m)).isPresent()) continue;
                if (note.body() == null) {
                    incomplete = true;
                    continue;
                }
                comment(work, server, discussion.id(), note, member, times.get(member))
                        .ifPresent(result::add);
            }
        }
        if (!before.equals(client.send(GitLabWorkRequests.REVISION, subject))) return Optional.empty();
        return Optional.of(new PartList(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty())
                .digested(Address.item(work.kind(), work.id())));
    }

    /** A thread stays when its first note is deleted. Then it has the writer and the time of the first note left. */
    private Optional<ItemContent.Part> thread(
            Work work, long server, GitLabNotes.Discussion discussion, Map<String, GitLabSelection.Times> times) {
        var first = discussion.notes().stream()
                .filter(note ->
                        !removals.isRemoved(server, Long.toString(note.author().id()), null))
                .findFirst()
                .orElse(null);
        if (first == null) return Optional.empty();
        var dates = times.get(first.location(discussion.id()).object());
        include(first, dates);
        var writer = new PersonIdentity(server, Long.toString(first.author().id()), null);
        var fields = new HashMap<String, String>();
        // GitLab gives no state to a thread that nobody can resolve.
        var resolved = discussion.resolved();
        resolved.ifPresent(state -> fields.put("resolved", state.toString()));
        if (resolved.orElse(false) && dates != null && dates.resolvedAt() != null)
            fields.put("resolvedAt", dates.resolvedAt().toString());
        if (!work.writers().isEmpty())
            fields.put("byAuthor", Boolean.toString(work.writers().contains(writer)));
        var part = new ItemContent.Part(PartType.THREAD, discussion.id(), discussion.id(), ItemContent.Format.TEXT, "")
                .fields(fields);
        var about = about(first);
        if (about != null) part = part.about(about);
        var created = first.createdAt() == null && dates != null ? dates.createdAt() : first.createdAt();
        return Optional.of(part.by(writer, null, created));
    }

    private static void include(GitLabNotes.Note note, GitLabSelection.@Nullable Times dates) {
        CapturedReferences.include(
                dates != null && dates.onCode()
                        ? DiscussionEntries.Kind.INLINE_COMMENT
                        : DiscussionEntries.Kind.ISSUE_COMMENT,
                note.id());
    }

    private Optional<ItemContent.Part> comment(
            Work work,
            long server,
            String thread,
            GitLabNotes.Note note,
            String key,
            GitLabSelection.@Nullable Times dates) {
        String author = Long.toString(note.author().id());
        if (removals.isRemoved(server, author, null)) return Optional.empty();
        include(note, dates);
        var writer = new PersonIdentity(server, author, null);
        var fields = new HashMap<String, String>();
        fields.put(PartList.THREAD, thread);
        if (!work.writers().isEmpty())
            fields.put("byAuthor", Boolean.toString(work.writers().contains(writer)));
        // The reply may already be visible before the mirror has its timestamps.
        var created = note.createdAt() == null && dates != null ? dates.createdAt() : note.createdAt();
        var part = new ItemContent.Part(
                        PartType.COMMENT, key, key, ItemContent.Format.TEXT, Objects.requireNonNull(note.body()))
                .fields(fields)
                .in(ItemContent.PartRef.of(PartType.THREAD, thread));
        var about = about(note);
        if (about != null) part = part.about(about);
        return Optional.of(part.by(writer, null, created));
    }

    /**
     * What a note on the change is about: the file under its path in the change, as GitHub names it, and the lines.
     * GitLab names both lines for a line that did not change.
     */
    private static ItemContent.@Nullable About about(GitLabNotes.Note note) {
        var place = note.position();
        if (place == null) return null;
        var path = place.newPath() == null || place.newPath().isBlank() ? place.oldPath() : place.newPath();
        if (path == null || path.isBlank()) return null;
        var file = ItemContent.PartRef.of(PartType.CHANGED_FILE, path);
        var commit = Optional.ofNullable(place.head()).filter(sha -> !sha.isBlank());
        boolean removed = place.newLine() == null;
        var end = removed ? place.oldLine() : place.newLine();
        if (end == null || end < 1) return new ItemContent.About(file, Optional.empty(), commit);
        var from = place.range() == null ? null : place.range().start();
        var start = from == null ? null : removed ? from.oldLine() : from.newLine();
        int first = start == null || start < 1 || start > end ? end : start;
        var side = removed ? Location.Side.OLD : Location.Side.NEW;
        return new ItemContent.About(file, Optional.of(Location.lines(side, first, end)), commit);
    }

    Optional<Address> pin(Work work, long server, GitLabNotes.Discussion discussion, GitLabNotes.Note note) {
        if (!discussion.visible(work.nativeId()) || !discussion.notes().contains(note) || note.body() == null)
            return Optional.empty();
        var key = note.location(discussion.id()).object();
        var item = Address.item(work.kind(), work.id());
        var address = item.part(PartType.COMMENT, key);
        var value = comment(
                work, server, discussion.id(), note, key, selection.times(work).get(key));
        if (value.isEmpty()) return Optional.empty();
        var opened = new PartList(List.of(value.orElseThrow()), Optional.empty())
                .digested(item)
                .open(address);
        return opened instanceof Content content
                ? Optional.of(address.at(content.value().version()))
                : Optional.empty();
    }

    Optional<Messages> messages(Work work, Address address) {
        try {
            return Optional.of(read(work, address).messages(address.item(), key -> key, _ -> false));
        } catch (RuntimeException failure) {
            log.debug(
                    "Could not read the comments: error={}", failure.getClass().getSimpleName());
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
                "Could not read the GitLab comments: error={}",
                failure.getClass().getSimpleName());
        return ProviderReadFailure.gap(failure);
    }

    Candidates search(Work work, Search search) {
        try {
            return read(work, search.root()).search(search);
        } catch (RuntimeException failure) {
            return Candidates.gap(gap(failure));
        }
    }
}
