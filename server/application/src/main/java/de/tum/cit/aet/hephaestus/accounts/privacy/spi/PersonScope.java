package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Verified identity closure, never inferred from names, logins, email or cached actor ids.
 *
 * @param names the logins, display names and Git names of {@code userIds} when the scope was resolved. They find no
 *     person: they only tell whether a text still names this one. A request keeps them, because the restriction of an
 *     erased person removes their profile before the erasure reads the last texts.
 * @param derivedResultIds results of other developers that go with the person, although no copy record names them.
 *     The module Reviews finds them
 */
public record PersonScope(
        @Nullable Long accountId,
        List<PersonIdentity> identities,
        List<Long> userIds,
        List<Long> conversationIds,
        List<Long> outlineDocumentIds,
        List<Long> scmArtifactIds,
        List<UUID> derivedJobIds,
        List<String> names,
        List<UUID> derivedResultIds) {
    public PersonScope(@Nullable Long accountId, List<PersonIdentity> identities, List<Long> userIds) {
        this(accountId, identities, userIds, List.of());
    }

    public PersonScope(
            @Nullable Long accountId, List<PersonIdentity> identities, List<Long> userIds, List<String> names) {
        this(accountId, identities, userIds, List.of(), List.of(), List.of(), List.of(), names, List.of());
    }

    public PersonScope(
            @Nullable Long accountId,
            List<PersonIdentity> identities,
            List<Long> userIds,
            List<Long> conversationIds,
            List<Long> outlineDocumentIds,
            List<Long> scmArtifactIds) {
        this(accountId, identities, userIds, conversationIds, outlineDocumentIds, scmArtifactIds, List.of());
    }

    public PersonScope(
            @Nullable Long accountId,
            List<PersonIdentity> identities,
            List<Long> userIds,
            List<Long> conversationIds,
            List<Long> outlineDocumentIds,
            List<Long> scmArtifactIds,
            List<UUID> derivedJobIds) {
        this(
                accountId,
                identities,
                userIds,
                conversationIds,
                outlineDocumentIds,
                scmArtifactIds,
                derivedJobIds,
                List.of(),
                List.of());
    }

    public PersonScope {
        identities = List.copyOf(identities);
        userIds = List.copyOf(userIds);
        conversationIds = List.copyOf(conversationIds);
        outlineDocumentIds = List.copyOf(outlineDocumentIds);
        scmArtifactIds = List.copyOf(scmArtifactIds);
        derivedJobIds = List.copyOf(derivedJobIds);
        // A request that the previous release froze has neither.
        names = names == null ? List.of() : List.copyOf(names);
        derivedResultIds = derivedResultIds == null ? List.of() : List.copyOf(derivedResultIds);
    }

    /** This person with the sources that name them. */
    public PersonScope withSources(
            List<Long> conversationIds, List<Long> outlineDocumentIds, List<Long> scmArtifactIds) {
        return new PersonScope(
                accountId,
                identities,
                userIds,
                conversationIds,
                outlineDocumentIds,
                scmArtifactIds,
                derivedJobIds,
                names,
                derivedResultIds);
    }

    /** This person with the review jobs and results that go with them. */
    public PersonScope withEvidence(List<UUID> derivedJobIds, List<UUID> derivedResultIds) {
        return new PersonScope(
                accountId,
                identities,
                userIds,
                conversationIds,
                outlineDocumentIds,
                scmArtifactIds,
                derivedJobIds,
                names,
                derivedResultIds);
    }
}
