package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** #5258: Resume keeps every frozen row and id, and runs a store again only when its selection grew. */
@Tag("unit")
class PersonDataSelectionRebuildTest {
    private final ObjectMapper mapper = JsonMapper.builder().build();
    private final PersonDataScopeResolver scopes = mock(PersonDataScopeResolver.class);
    private final PersonDataRegistry registry = mock(PersonDataRegistry.class);

    @Test
    void shouldKeepTheReceiptOfAnUnchangedStoreAndDropTheReceiptOfAStoreWhoseSelectionGrew() {
        var identity = new PersonIdentity(7L, "42", null);
        var frozenScope = new PersonScope(1L, List.of(identity), List.of(10L), List.of(), List.of(100L), List.of());
        when(scopes.resolve(1L, List.of()))
                .thenReturn(new PersonScope(1L, List.of(identity), List.of(11L), List.of(), List.of(101L), List.of()));
        // Each store mock is stubbed before the registry's stubbing starts.
        var stores = List.of(store("grew"), store("same"));
        when(registry.stores()).thenReturn(stores);
        when(registry.select(any())).thenReturn(Map.of("grew", selection("b"), "same", selection("a")));
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();
        var receipt = new PersonDataStoreReceipt(1, Instant.EPOCH, null);
        request.setCompletedJson(mapper.writeValueAsString(Map.of("grew", receipt, "same", receipt)));

        var rebuilt = PersonDataSelectionRebuild.rebuild(
                scopes, registry, mapper, request, frozenScope, Map.of("grew", selection("a"), "same", selection("a")));

        assertThat(rebuilt.get("grew")).isEqualTo(selection("a", "b"));
        assertThat(rebuilt.get("same")).isEqualTo(selection("a"));
        assertThat(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()))
                .containsOnlyKeys("same");
        var scope = mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class);
        assertThat(scope.identities()).containsExactly(identity);
        assertThat(scope.userIds()).containsExactly(10L, 11L);
        assertThat(scope.outlineDocumentIds()).containsExactly(100L, 101L);
    }

    /**
     * An administrator added an Outline identity next to the account that the account does not link. Resume resolves
     * the account from the account, and that identity on its own, so a document that names it since is found too.
     */
    @Test
    void shouldFindNewMatchesOfAnIdentityAddedNextToTheAccountWhenItResolvesTheAccountFromTheAccount() {
        var linked = new PersonIdentity(7L, "42", null);
        var added = new PersonIdentity(8L, "outline-person", "team");
        var frozenScope = new PersonScope(1L, List.of(linked, added), List.of(), List.of(), List.of(100L), List.of());
        when(scopes.resolve(1L, List.of()))
                .thenReturn(new PersonScope(1L, List.of(linked), List.of(), List.of(), List.of(100L), List.of()));
        when(scopes.resolve(1L, List.of(added)))
                .thenReturn(new PersonScope(
                        1L, List.of(linked, added), List.of(), List.of(), List.of(100L, 200L), List.of()));
        when(registry.stores()).thenReturn(List.of());
        when(registry.select(any())).thenReturn(Map.of());
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();

        PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, request, frozenScope, Map.of());

        var scope = mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class);
        assertThat(scope.identities()).containsExactly(linked, added);
        assertThat(scope.outlineDocumentIds()).containsExactly(100L, 200L);
    }

    private static PersonDataContributor store(String name) {
        var store = mock(PersonDataContributor.class);
        when(store.store()).thenReturn(name);
        when(store.selectionMustStayUnchanged()).thenReturn(true);
        return store;
    }

    private static PersonDataSelection selection(String... ids) {
        return new PersonDataSelection(List.of(ids).stream()
                .map(id -> new PersonDataSelection.RowKey(Map.of("id", id)))
                .toList());
    }
}
