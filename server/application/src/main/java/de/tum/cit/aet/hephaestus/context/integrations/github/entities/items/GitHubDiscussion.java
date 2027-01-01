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
    private PartList read(Work work, Address address, @Nullable String submission) {
        for (int attempt = 0; attempt < ProviderReadFailure.READS_OF_CHANGING_WORK; attempt++) {
            var read = readOnce(work, address, submission);
            if (read.isPresent()) return read.orElseThrow();
        }
        throw ProviderReadFailure.keptChanging();
    }

    private Optional<PartList> readOnce(Work work, Address address, @Nullable String submission) {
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
            if (submission != null && !review) continue;
            var at = new Conversation(work.repository(), work.number(), review, Optional.empty());
            if (address.partKey().filter(m -> !m.startsWith(at.prefix())).isPresent()) continue;
            for (var message : client.send(GitHubRequests.MESSAGES, at)) {
                String member = at.prefix() + message.id();
                if (address.partKey().filter(m -> !member.equals(m)).isPresent()) continue;
                if (submission != null) {
                    var id = message.pullRequestReviewId();
                    if (id == null || id <= 0) {
                        incomplete = true;
                        continue;
                    }
                    if (!submission.equals(id.toString())) continue;
                }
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
                result.add(comment(work, server, at, message, author, member, times.get(member), submission == null));
            }
        }
        if (!before.equals(client.send(GitHubWorkRequests.REVISION, subject))) return Optional.empty();
        return Optional.of(new PartList(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty())
                .digested(Address.item(work.kind(), work.id())));
    }

    /**
     * One comment. A comment on a line is about that line of the changed file, in the commit that GitHub names. A
     * comment that was submitted with a review is inside that review.
     *
     * @param ofChange false for a review that is read as an item. It has no part of its pull request, so its
     *     comments point to none
     */
    private static ItemContent.Part comment(
            Work work,
            long server,
            Conversation at,
            GitHubRequests.Message message,
            String author,
            String key,
            GitHubSelection.@Nullable Times dates,
            boolean ofChange) {
        var writer = new PersonIdentity(server, author, null);
        var fields = new HashMap<String, String>();
        fields.put(PartList.THREAD, at.prefix() + (message.parent() == null ? message.id() : message.parent()));
        if (!work.writers().isEmpty())
            fields.put("byAuthor", Boolean.toString(work.writers().contains(writer)));

        // The reply can already be visible on GitHub before the mirror has its timestamps.
        var created = message.createdAt() == null && dates != null ? dates.createdAt() : message.createdAt();
        if (dates != null && dates.resolvedAt() != null)
            fields.put("resolvedAt", dates.resolvedAt().toString());
        var part = new ItemContent.Part(
                        PartType.COMMENT, key, key, ItemContent.Format.TEXT, Objects.requireNonNull(message.body()))
                .fields(fields);
        if (ofChange) {
            var review = message.pullRequestReviewId();
            if (review != null && review > 0)
                part = part.in(ItemContent.PartRef.of(PartType.REVIEW, review.toString()));
            var about = about(message);
            if (about != null) part = part.about(about);
        }
        return created == null ? part : part.by(writer, null, created);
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
                work, server, at, message, author, key, selection.times(work).get(key), true);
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
            return Optional.of(read(work, address, null)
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

    Answer open(Work work, Address address, @Nullable String submission) {
        try {
            return read(work, address, submission).open(address);
        } catch (RuntimeException failure) {
            ProviderReadFailure.throwIfAway(failure);
            return ProviderReadFailure.gap(failure);
        }
    }

    Candidates search(Work work, Search search, @Nullable String submission) {
        try {
            return read(work, search.root(), submission).search(search);
        } catch (RuntimeException failure) {
            return Candidates.gap(ProviderReadFailure.gap(failure));
        }
    }
}
