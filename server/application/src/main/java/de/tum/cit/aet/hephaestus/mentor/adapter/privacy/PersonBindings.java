package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.PrivateReviewRequesters;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The parameters that a copying store binds beyond those of every store. {@code :copies} holds the person's exact
 * provider identities that {@link CopiedIdentityMatch} compares. {@code :activeWorkspaces} holds the workspaces where
 * the person has a membership, also one that they left, and the workspaces that hold an item of their sources. Each
 * source owner declares the item kinds of its sources. {@code :privateReviews} holds the private reviews that the person
 * asked for.
 */
@Component
@ConditionalOnServerRole
public class PersonBindings {
    private final PersonIdentityResolver identities;
    private final AccountMembershipWorkspaces memberships;
    private final ItemIndexService items;
    private final List<PersonSourceIdentityContributor> sources;
    private final PrivateReviewRequesters privateReviews;

    public PersonBindings(
            PersonIdentityResolver identities,
            AccountMembershipWorkspaces memberships,
            ItemIndexService items,
            List<PersonSourceIdentityContributor> sources,
            PrivateReviewRequesters privateReviews) {
        this.identities = identities;
        this.memberships = memberships;
        this.items = items;
        this.sources = List.copyOf(sources);
        this.privateReviews = privateReviews;
    }

    PersonIdentityResolver identities() {
        return identities;
    }

    Map<String, Object> of(PersonScope person, ObjectMapper mapper) {
        var bindings = new HashMap<>(JdbcPersonDataStore.parameters(person, mapper));
        bindings.put(
                "copies",
                mapper.writeValueAsString(CapturedPersonDataContributor.copiedIdentities(person, identities)));
        bindings.put(
                "activeWorkspaces",
                new SqlArrayValue("bigint", activeWorkspaces(person).toArray()));
        bindings.put(
                "privateReviews",
                new SqlArrayValue("uuid", privateReviews(person).toArray()));
        return bindings;
    }

    /** The private reviews that the person asked for: their results name nobody. */
    List<UUID> privateReviews(PersonScope person) {
        Long account = person.accountId();
        return account == null ? List.of() : privateReviews.reviewsOf(account);
    }

    private List<Long> activeWorkspaces(PersonScope person) {
        var workspaces = new TreeSet<Long>();
        Long account = person.accountId();
        if (account != null) workspaces.addAll(memberships.membershipWorkspaceIds(account));
        for (var source : sources)
            workspaces.addAll(items.workspacesWithSources(source.itemKinds(), sourceIds(source.scope(), person)));
        return List.copyOf(workspaces);
    }

    private static List<Long> sourceIds(PersonSourceScope scope, PersonScope person) {
        return switch (scope) {
            case SCM_SOURCES -> person.scmArtifactIds();
            case CONVERSATIONS -> person.conversationIds();
            case DOCUMENTS -> person.outlineDocumentIds();
            // The team keeps its work after an erasure, so a person's scope names no team item.
            case TEAM_ITEMS -> List.of();
            // The Mentor holds nothing about captured work, and the owner's membership names its workspace.
            case CAPTURED_WORK -> List.of();
        };
    }
}
