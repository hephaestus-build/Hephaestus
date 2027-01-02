package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.accounts.account.people.People.AccountView;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.Evidence;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDeliveriesDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackDeliveriesDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Settled;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The feedback plan of a piece of work as its author and the admins of the workspace read it. It has the entries for
 * the work only: what a personal session tells a person stays between the two.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class FeedbackDeliveries {
    private final ItemPlans plans;
    private final ItemSends sends;
    private final AuthorRemovals removals;
    private final FeedbackDecisions decisions;
    private final Evidence evidence;
    private final GitProviderRegistry actors;
    private final PersonIdentityResolver identities;
    private final de.tum.cit.aet.hephaestus.accounts.account.people.People accounts;
    private final WorkspaceAccessService access;
    private final WorkspaceAdminAssurance assurance;

    @Transactional
    public FeedbackDeliveriesDTO read(long workspaceId, long itemId, long reader) {
        boolean author = isAuthor(workspaceId, itemId, reader);
        if (!author) requireAdmin();
        return plan(workspaceId, itemId, author);
    }

    @Transactional
    public FeedbackDeliveriesDTO settle(long workspaceId, long itemId, String key, long person, boolean posted) {
        boolean author = isAuthor(workspaceId, itemId, person);
        if (!author) {
            requireAdmin();
            // Somebody else's work: the admin proves their passkey, as for a review of it.
            assurance.require(true);
        }
        if (sends.find(workspaceId, key)
                .filter(saved -> saved.itemId() == itemId)
                .isEmpty()) throw new EntityNotFoundException("Comment", key);
        sends.settle(workspaceId, itemId, key, person, posted);
        decisions.work(workspaceId, itemId);
        return plan(workspaceId, itemId, author);
    }

    /** Only the author asks for it, also when an admin could: an admin removes a comment at the provider. */
    @Transactional
    public FeedbackDeliveriesDTO remove(long workspaceId, long itemId, String key, long person) {
        if (!isAuthor(workspaceId, itemId, person))
            throw new AccessForbiddenException("Only the author of the work can have a comment removed.");
        removals.ask(workspaceId, itemId, key);
        return plan(workspaceId, itemId, true);
    }

    private boolean isAuthor(long workspaceId, long itemId, long person) {
        var work = evidence.work(workspaceId, itemId)
                .orElseThrow(() -> new EntityNotFoundException("Item", Long.toString(itemId)));
        Long author = work.authorActorId();
        if (author == null) return false;
        var actor = actors.actors(List.of(author)).get(author);
        return actor != null
                && identities
                        .accountFor(new PersonIdentity(actor.serverId(), actor.providerUserKey(), null))
                        .filter(account -> account == person)
                        .isPresent();
    }

    private void requireAdmin() {
        if (!access.isAdminWithoutElevation())
            throw new AccessForbiddenException("Only the author of the work or a workspace admin can read this.");
    }

    private FeedbackDeliveriesDTO plan(long workspaceId, long itemId, boolean author) {
        var plan = plans.picture(workspaceId, itemId);
        var comments = removals.shown(workspaceId, itemId);
        Map<EntryKey, Settled> settled = sends.settled(workspaceId, itemId);
        Map<Long, AccountView> people = accounts.findAll(settled.values().stream()
                .map(Settled::by)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return new FeedbackDeliveriesDTO(
                plan.n(),
                plan.entries().stream()
                        .filter(entry -> entry.key().place() == Place.WORK)
                        .map(entry -> {
                            var said = settled.get(entry.key());
                            var comment = comments.get(entry.key());
                            var removal = comment == null || (!author && comment.state() == Removal.AVAILABLE)
                                    ? null
                                    : comment.state();
                            // While its removal waits, the comment is there and nobody writes one.
                            boolean leaves = !entry.unsure() && (removal == Removal.ASKED || removal == Removal.HELD);
                            return new FeedbackDeliveriesDTO.Entry(
                                    entry.key().problem(),
                                    People.account(entry.key().person()),
                                    leaves
                                            ? FeedbackDeliveriesDTO.State.SAID
                                            : FeedbackDeliveriesDTO.State.valueOf(
                                                    entry.state().name()),
                                    entry.unsure(),
                                    leaves ? null : entry.held(),
                                    entry.reason(),
                                    said == null ? null : name(people, said.by()),
                                    said == null ? null : said.at(),
                                    author && comment != null ? comment.key() : null,
                                    removal);
                        })
                        .toList(),
                // Whoever may read the plan may also say what they saw.
                true);
    }

    private static @Nullable String name(Map<Long, AccountView> people, @Nullable Long account) {
        var person = account == null ? null : people.get(account);
        return person == null || person.erased() ? null : person.displayName();
    }
}
