package de.tum.cit.aet.hephaestus.evaluation.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class DocumentCaseAccessTest {
    @Test
    void aLinkedWriterCanWithdrawPermissionWithoutBeingAnAuthorOfTheSavedItem() {
        var identities = mock(PersonIdentityResolver.class);
        var people = mock(People.class);
        var consent = new CasePeople(mock(), mock(), mock(), identities, people);
        var writer = new PersonIdentity(7, "U11", "T2");
        var deps = new CaseAccess.Dependencies(
                1,
                DocumentEvents.DOCUMENT.value(),
                22L,
                List.of(),
                Set.of(writer),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                Set.of(),
                List.of());
        when(identities.accountFor(writer)).thenReturn(Optional.of(23L));
        when(people.findAll(Set.of(23L)))
                .thenReturn(Map.of(
                        23L, new People.AccountView(23, Account.Status.ACTIVE, "Pat", AiChoice.CLOUD, null, true)))
                .thenReturn(Map.of(
                        23L, new People.AccountView(23, Account.Status.ACTIVE, "Pat", AiChoice.NO_AI, null, true)));
        assertThat(consent.anyRefuses(deps)).isFalse();
        assertThat(consent.anyRefuses(deps)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRefuseAStoredCaseBeforeReadingAnotherImportOrAnUnboundDocument(boolean hold) {
        var items = mock(ProductItemQuery.class);
        var source = mock(CaseSource.class);
        var admins = mock(StandingWorkspaceAccess.class);
        when(admins.mayAdminister(7L, 9L)).thenReturn(true);
        var access = new CaseAccess(
                mock(), source, mock(), items, admins, mock(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var deps = new CaseAccess.Dependencies(
                1L,
                DocumentEvents.DOCUMENT.value(),
                22L,
                List.of(),
                Set.of(),
                List.of(),
                List.of(),
                List.of(),
                Set.of(),
                Set.of(),
                List.of());
        var saved = new CaseAccess.SavedCase(
                UUID.randomUUID(), 7L, 9L, 42L, "version", Instant.EPOCH, Instant.EPOCH.plusSeconds(60), deps);
        for (var item : List.of(
                new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 23L),
                new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, 21L),
                new ItemRef(7L, 42L, DocumentEvents.DOCUMENT, null))) {
            when(items.find(7L, 42L)).thenReturn(Optional.of(item));
            assertThat(access.check(saved, hold)).isEqualTo(CaseAccess.Access.ENDED);
        }
        verifyNoInteractions(source);
    }
}
