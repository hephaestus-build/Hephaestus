package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope.StoredOwnerOperation;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonEvidenceErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Resolves the subject's identities and derived evidence in the transaction that reads the person's stores. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@StoredOwnerOperation
class PersonDataScopeResolver {
    private final PersonIdentityResolver identities;
    private final List<PersonEvidenceErasure> evidenceStores;
    private final OwnerScope owners;

    PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> subjects) {
        PersonScope person = identities.resolve(accountId, subjects);
        bind(person);
        return withEvidence(person);
    }

    /**
     * What an erasure of {@code person} selects and erases: also the rows at the other addresses of the person's team.
     * The request keeps the scope of {@link #resolve}, so a delivery of the same preview never shows those rows.
     */
    PersonScope forErasure(PersonScope person) {
        PersonScope everywhere = identities.atEveryAddress(person);
        return everywhere.equals(person) ? person : withEvidence(everywhere);
    }

    void bind(PersonScope person) {
        if (person.accountId() != null) owners.ofJob(person.accountId());
    }

    private PersonScope withEvidence(PersonScope resolved) {
        var derivedJobs = Stream.concat(
                        resolved.derivedJobIds().stream(),
                        evidenceStores.stream().flatMap(store -> store.jobsContaining(resolved).stream()))
                .distinct()
                .sorted()
                .toList();
        var derivedResults = Stream.concat(
                        resolved.derivedResultIds().stream(),
                        evidenceStores.stream().flatMap(store -> store.resultsWithoutMakers(resolved).stream()))
                .distinct()
                .sorted()
                .toList();
        return new PersonScope(
                resolved.accountId(),
                resolved.identities(),
                resolved.userIds(),
                resolved.conversationIds(),
                resolved.outlineDocumentIds(),
                resolved.scmArtifactIds(),
                derivedJobs,
                resolved.names(),
                derivedResults);
    }
}
