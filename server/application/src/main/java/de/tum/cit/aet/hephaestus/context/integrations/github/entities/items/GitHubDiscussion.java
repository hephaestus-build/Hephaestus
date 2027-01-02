package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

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
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderReadFailure;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubSelection.Work;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** GitHub assigns review replies and issue comments independent numbers. Match only within the selected item. */
@Slf4j
@Component
@ConditionalOnServerRole
public class GitHubDiscussion {
    private final ConnectionClients clients;
    private final Removals removals;
    private final GitHubSelection selection;

    GitHubDiscussion(@Lazy ConnectionClients clients, Removals removals, GitHubSelection selection) {
        this.selection = selection;
        this.clients = clients;
        this.removals = removals;
    }

    /** A comment or a push during the read changes the work. Then the list can miss a message that is still there. */
    private PartList read(Work work, Address address) {
        for (int attempt = 0; attempt < ProviderReadFailure.READS_OF_CHANGING_WORK; attempt++) {
            var read = address.is(PartType.THREAD) ? threads(work, address) : readOnce(work, address);
            if (read.isPresent()) return read.orElseThrow();
        }
        throw ProviderReadFailure.keptChanging();
    }

    private Optional<PartList> readOnce(Work work, Address address) {
        var times = selection.times(work);
        var client = clients.open(work.receiver());
        boolean pull = ItemKind.GITHUB_PULL_REQUEST.equals(work.kind());
        var subject = new Conversation(work.repository(), work.number(), pull, Optional.empty());
        var before = client.send(GitHubWorkRequests.REVISION, subject);
        if (!work.node().equals(before.node())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        // The bound client returns only after reading the last page, or throws on a failed listing.
        var result = new ArrayList<ItemContent.Part>();
        boolean incomplete = false;
        for (boolean review : pull ? List.of(false, true) : List.of(false)) {
            var at = new Conversation(work.repository(), work.number(), review, Optional.empty());
            if (address.partKey().filter(m -> !m.startsWith(at.prefix())).isPresent()) continue;
            for (var message : client.send(GitHubRequests.MESSAGES, at)) {
                String member = at.prefix() + message.id();
                if (address.partKey().filter(m -> !member.equals(m)).isPresent()) continue;
                if (message.id() <= 0
                        || message.body() == null
                        || message.user() == null
                        || message.user().id() <= 0) {
                    incomplete = true;
                    continue;
                }
                String author = Long.toString(message.user().id());
                if (removals.isRemoved(server, author, null)) continue;
                CapturedReferences.include(
                        review ? DiscussionEntries.Kind.INLINE_COMMENT : DiscussionEntries.Kind.ISSUE_COMMENT,
                        message.id());
                result.add(comment(work, server, at, message, author, member, times.get(member)));
            }
        }
        if (!before.equals(client.send(GitHubWorkRequests.REVISION, subject))) return Optional.empty();
        return Optional.of(new PartList(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty())
                .digested(Address.item(work.kind(), work.id())));
    }

    /**
     * The threads on the change. GitHub names a thread by its first comment. That name stays when the first comment is
     * deleted, because the replies still name it. Then the thread has the writer and the time of the first comment that
     * is left. A thread without a comment is none.
     */
    private Optional<PartList> threads(Work work, Address address) {
        var times = selection.times(work);
        var client = clients.open(work.receiver());
        var at = new Conversation(work.repository(), work.number(), true, Optional.empty());
        var before = client.send(GitHubWorkRequests.REVISION, at);
        if (!work.node().equals(before.node())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        var comments = new LinkedHashMap<Long, List<GitHubRequests.Message>>();
        var roots = new HashMap<Long, Long>();
        for (var message : client.send(GitHubRequests.MESSAGES, at)) {
            long root = root(message);
            roots.put(message.id(), root);
            comments.computeIfAbsent(root, _ -> new ArrayList<>()).add(message);
        }
        var result = new ArrayList<ItemContent.Part>();
        boolean incomplete = false;
        for (var thread : client.send(GitHubRequests.THREADS, at)) {
            var root = roots.get(thread.firstComment());
            if (root == null) {
                incomplete = true;
                continue;
            }
            String key = at.prefix() + root;
            if (address.partKey().filter(asked -> !key.equals(asked)).isPresent()) continue;
            var said = comments.getOrDefault(root, List.of());
            if (said.stream()
                    .anyMatch(
                            message -> message.user() == null || message.user().id() <= 0)) incomplete = true;
            said.stream()
                    .filter(message -> message.user() != null
                            && message.user().id() > 0
                            && !removals.isRemoved(
                                    server, Long.toString(message.user().id()), null))
                    .findFirst()
                    .ifPresent(first -> result.add(
                            thread(work, server, key, first, thread.resolved(), times.get(at.prefix() + first.id()))));
        }
        if (!before.equals(client.send(GitHubWorkRequests.REVISION, at))) return Optional.empty();
        return Optional.of(new PartList(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty())
                .digested(Address.item(work.kind(), work.id())));
    }

    /** The comment that opened the thread of this comment. */
    private static long root(GitHubRequests.Message message) {
        return Objects.requireNonNullElse(message.parent(), message.id());
    }

    private static ItemContent.Part thread(
            Work work,
            long server,
            String key,
            GitHubRequests.Message first,
            boolean resolved,
            GitHubSelection.@Nullable Times dates) {
        CapturedReferences.include(DiscussionEntries.Kind.INLINE_COMMENT, first.id());
        var writer = new PersonIdentity(
                server, Long.toString(Objects.requireNonNull(first.user()).id()), null);
        var fields = new HashMap<String, String>();
        fields.put("resolved", Boolean.toString(resolved));
        // GitHub names no time. The mirror has it from the event, and the thread can be open again since then.
        if (resolved && dates != null && dates.resolvedAt() != null)
            fields.put("resolvedAt", dates.resolvedAt().toString());
        if (!work.writers().isEmpty())
            fields.put("byAuthor", Boolean.toString(work.writers().contains(writer)));
        var part = new ItemContent.Part(PartType.THREAD, key, key, ItemContent.Format.TEXT, "").fields(fields);
        var about = about(first);
        if (about != null) part = part.about(about);
        var created = first.createdAt() == null && dates != null ? dates.createdAt() : first.createdAt();
        return part.by(writer, null, created);
    }

    /**
     * One comment. A comment on a line is about that line of the changed file, in the commit that GitHub names. It
     * stands in its thread, and its field {@code review} names the review that it was submitted with.
     */
    private static ItemContent.Part comment(
            Work work,
            long server,
            Conversation at,
            GitHubRequests.Message message,
            String author,
            String key,
            GitHubSelection.@Nullable Times dates) {
        var writer = new PersonIdentity(server, author, null);
        var fields = new HashMap<String, String>();
        fields.put(PartList.THREAD, at.prefix() + root(message));
        if (!work.writers().isEmpty())
            fields.put("byAuthor", Boolean.toString(work.writers().contains(writer)));

        // The reply can already be visible on GitHub before the mirror has its timestamps.
        var created = message.createdAt() == null && dates != null ? dates.createdAt() : message.createdAt();
        var review = message.pullRequestReviewId();
        if (review != null && review > 0) fields.put("review", review.toString());
        var part = new ItemContent.Part(
                        PartType.COMMENT, key, key, ItemContent.Format.TEXT, Objects.requireNonNull(message.body()))
                .fields(fields);
        // GitHub keeps no thread of the comments under the description.
        if (at.review()) part = part.in(ItemContent.PartRef.of(PartType.THREAD, at.prefix() + root(message)));
        var about = about(message);
        if (about != null) part = part.about(about);
        return part.by(writer, null, created);
    }

    private static ItemContent.@Nullable About about(GitHubRequests.Message message) {
        var path = message.path();
        if (path == null || path.isBlank()) return null;
        var file = ItemContent.PartRef.of(PartType.CHANGED_FILE, path);
        // GitHub names no line for a comment whose line is no longer in the change. Then the first commit has it.
        boolean current = message.line() != null;
        var end = current ? message.line() : message.originalLine();
        var start = current ? message.startLine() : message.originalStartLine();
        var commit = Optional.ofNullable(current ? message.commit() : message.originalCommit())
                .filter(sha -> !sha.isBlank());
        if (end == null || end < 1) return new ItemContent.About(file, Optional.empty(), commit);
        int first = start == null || start < 1 || start > end ? end : start;
        var side = "LEFT".equals(message.side()) ? Location.Side.OLD : Location.Side.NEW;
        return new ItemContent.About(file, Optional.of(Location.lines(side, first, end)), commit);
    }

    /** The same fields as a later open, from the exact message that passed the live author and body checks. */
    public Optional<Address> pin(
            ConnectionClient client, GitHubSubjects.Subject subject, Conversation at, GitHubRequests.Message message) {
        var work = selection.delivered(client.receiver(), subject).orElse(null);
        if (work == null || message.user() == null || message.body() == null) return Optional.empty();
        long server = client.principal().server();
        String author = Long.toString(message.user().id());
        if (removals.isRemoved(server, author, null)) return Optional.empty();
        String key = at.prefix() + message.id();
        var value = comment(
                work, server, at, message, author, key, selection.times(work).get(key));
        var item = Address.item(work.kind(), work.id());
        var address = item.part(PartType.COMMENT, key);
        var opened =
                new PartList(List.of(value), Optional.empty()).digested(item).open(address);
        return opened instanceof Content content
                ? Optional.of(address.at(content.value().version()))
                : Optional.empty();
    }

    Optional<Messages> messages(Work work, Address address) {
        try {
            return Optional.of(read(work, address)
                    .messages(
                            address.item(),
                            key -> key.startsWith("review:") ? key.substring("review:".length()) : key,
                            key -> key.startsWith("issue:")));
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
            return ProviderReadFailure.gap(failure);
        }
    }

    Candidates search(Work work, Search search) {
        try {
            return read(work, search.root()).search(search);
        } catch (RuntimeException failure) {
            return Candidates.gap(ProviderReadFailure.gap(failure));
        }
    }
}
