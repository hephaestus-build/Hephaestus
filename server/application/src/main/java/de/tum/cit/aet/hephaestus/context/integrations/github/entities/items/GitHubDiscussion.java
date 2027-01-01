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
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemMembers.Member;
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
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private ItemMembers read(Work work, Address address, @Nullable String submission) {
        for (int attempt = 0; attempt < ProviderReadFailure.READS_OF_CHANGING_WORK; attempt++) {
            var read = readOnce(work, address, submission);
            if (read.isPresent()) return read.orElseThrow();
        }
        throw ProviderReadFailure.keptChanging();
    }

    private Optional<ItemMembers> readOnce(Work work, Address address, @Nullable String submission) {
        var times = selection.times(work);
        var client = clients.open(work.receiver());
        boolean pull = ItemKind.GITHUB_PULL_REQUEST.equals(work.kind());
        var subject = new Conversation(work.repository(), work.number(), pull, Optional.empty());
        var before = client.send(GitHubWorkRequests.REVISION, subject);
        if (!work.node().equals(before.node())) throw new SecurityException("The selected work changed");
        long server = client.principal().server();
        // The bound client returns only after reading the last page, or throws on a failed listing.
        var result = new ArrayList<Member>();
        boolean incomplete = false;
        for (boolean review : pull ? List.of(false, true) : List.of(false)) {
            if (submission != null && !review) continue;
            var at = new Conversation(work.repository(), work.number(), review, Optional.empty());
            if (address.member().filter(m -> !m.startsWith(at.prefix())).isPresent()) continue;
            for (var message : client.send(GitHubRequests.MESSAGES, at)) {
                String member = at.prefix() + message.id();
                if (address.member().filter(m -> !member.equals(m)).isPresent()) continue;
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
                result.add(member(work, server, at, message, author, member, times.get(member)));
            }
        }
        if (!before.equals(client.send(GitHubWorkRequests.REVISION, subject))) return Optional.empty();
        return Optional.of(new ItemMembers(result, incomplete ? Optional.of(Gap.INCOMPLETE) : Optional.empty()));
    }

    private static Member member(
            Work work,
            long server,
            Conversation at,
            GitHubRequests.Message message,
            String author,
            String member,
            GitHubSelection.@Nullable Times dates) {
        var writer = new PersonIdentity(server, author, null);
        var fields = new ArrayList<ItemContent.Part>();
        Member.field(fields, "thread", at.prefix() + (message.parent() == null ? message.id() : message.parent()));
        if (!work.writers().isEmpty())
            Member.field(fields, "byAuthor", work.writers().contains(writer));

        // The reply can already be visible on GitHub before the mirror has its timestamps.
        var created = message.createdAt() == null && dates != null ? dates.createdAt() : message.createdAt();
        Member.field(fields, "createdAt", created);
        if (dates != null) Member.field(fields, "resolvedAt", dates.resolvedAt());
        Member.field(fields, "body", message.body());
        return new Member(member, fields, Set.of(writer)).authored(writer, created);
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
        var value = member(
                work, server, at, message, author, key, selection.times(work).get(key));
        var address = new Address(work.kind(), work.id(), "discussion", Optional.of(key), Optional.empty());
        var opened = new ItemMembers(List.of(value), Optional.empty()).open(address);
        return opened instanceof Content content
                ? Optional.of(address.at(content.value().version()))
                : Optional.empty();
    }

    Optional<Messages> messages(Work work, Address address) {
        try {
            return Optional.of(read(work, address, null)
                    .discussion(
                            address.item(),
                            key -> key.startsWith("review:") ? key.substring("review:".length()) : key,
                            key -> key.startsWith("issue:")));
        } catch (RuntimeException failure) {
            log.debug(
                    "Could not read the discussion: error={}",
                    failure.getClass().getSimpleName());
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
            return new Candidates(
                    List.of(), Optional.of(ProviderReadFailure.gap(failure)), Optional.empty(), Optional.empty());
        }
    }
}
