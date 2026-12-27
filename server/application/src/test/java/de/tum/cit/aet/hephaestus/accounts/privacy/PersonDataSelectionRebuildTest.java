package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** #5258: Resume keeps every frozen row and id, and names the rows that a store whose step ran gained since. */
@Tag("unit")
class PersonDataSelectionRebuildTest {
    // As the application's mapper: a stored selection omits erasedBefore when it is 0 (application.yml).
    private final ObjectMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();
    private final PersonDataScopeResolver scopes = mock(PersonDataScopeResolver.class);
    private final PersonDataRegistry registry = mock(PersonDataRegistry.class);

    @BeforeEach
    void resolveOneAddressOnly() {
        when(scopes.forErasure(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void shouldNameTheRowsThatAStoreWithAReceiptGainedAndHandItsCountToTheSelection() {
        var identity = new PersonIdentity(7L, "42", null);
        var frozenScope = new PersonScope(1L, List.of(identity), List.of(10L), List.of(), List.of(100L), List.of());
        when(scopes.resolve(1L, List.of()))
                .thenReturn(new PersonScope(1L, List.of(identity), List.of(11L), List.of(), List.of(101L), List.of()));
        var stores = List.of(store("grew"), store("same"));
        when(registry.stores()).thenReturn(stores);
        when(registry.select(any())).thenReturn(Map.of("grew", selection("b"), "same", selection("a")));
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();
        var receipt = new PersonDataStoreReceipt(1, Instant.EPOCH, null);
        request.setCompletedJson(mapper.writeValueAsString(Map.of("grew", receipt, "same", receipt)));

        var rebuilt = PersonDataSelectionRebuild.rebuild(
                scopes, registry, mapper, request, frozenScope, Map.of("grew", selection("a"), "same", selection("a")));

        assertThat(rebuilt.get("grew")).isEqualTo(unerased(selection("a", "b"), 1, "b"));
        assertThat(rebuilt.get("same")).isEqualTo(selection("a"));
        // A server of the previous release ignores the unerased rows: without the receipt it runs the whole selection.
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

    /** A row that is left can be one that its step erased, so the frozen selection does not say whether it is new. */
    @Test
    void shouldKeepTheRowsThatAreLeftAsUnerasedAndTakeTheReceiptsOfTheirStoresAndOfTheCopies() {
        var frozenScope = withResults(new UUID(0, 1));
        when(scopes.resolve(1L, List.of())).thenReturn(frozenScope);
        var stores = List.of(
                leaving(store("empty"), selection(), selection("a")),
                leaving(store("filled"), selection("a", "b"), selection("a", "b")),
                leaving(store("live", false), selection("c"), selection("c")),
                leaving(store(ErasureOrder.COPIES), selection(), selection("7")));
        when(registry.stores()).thenReturn(stores);
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();
        var receipt = new PersonDataStoreReceipt(1, Instant.EPOCH, null);
        request.setCompletedJson(mapper.writeValueAsString(
                Map.of("empty", receipt, "filled", receipt, "live", receipt, ErasureOrder.COPIES, receipt)));
        var frozen = Map.of(
                "empty",
                selection("a"),
                "filled",
                selection("a"),
                "live",
                selection(),
                ErasureOrder.COPIES,
                selection("7"));

        var left = PersonDataSelectionRebuild.left(scopes, registry, mapper, request, frozenScope, frozen);

        assertThat(left).containsOnly(Map.entry("filled", 2), Map.entry("live", 1));
        assertThat(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()))
                .containsOnlyKeys("empty", "live");
        Map<String, PersonDataSelection> kept =
                mapper.readValue(Objects.requireNonNull(request.getSelectionsJson()), new TypeReference<>() {});
        assertThat(kept)
                .containsOnly(
                        Map.entry("empty", selection("a")),
                        Map.entry("filled", unerased(selection("a", "b"), 1, "a", "b")),
                        Map.entry("live", selection("c")),
                        Map.entry(ErasureOrder.COPIES, unerased(selection("7"), 1, "7")));
    }

    private static PersonDataRegistry.Store leaving(
            PersonDataRegistry.Store store, PersonDataSelection left, PersonDataSelection selected) {
        when(store.owner().find(any(DataOwner.Left.class))).thenReturn(new DataOwner.Selected(left));
        when(store.owner().find(any(DataOwner.Rows.class))).thenReturn(new DataOwner.Selected(selected));
        return store;
    }

    /** A step that ran took the person off the commits, so only the request still knows the results of their change. */
    @Test
    void shouldKeepTheResultsThatTheRequestFrozeAndAddThoseThatTheScopeFindsNow() {
        UUID frozenResult = new UUID(0, 1);
        UUID foundNow = new UUID(0, 2);
        var frozenScope = withResults(frozenResult);
        when(scopes.resolve(1L, List.of())).thenReturn(withResults(foundNow));
        when(registry.stores()).thenReturn(List.of());
        when(registry.select(withResults(frozenResult, foundNow))).thenReturn(Map.of());
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();

        PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, request, frozenScope, Map.of());

        verify(registry).select(withResults(frozenResult, foundNow));
        assertThat(mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class))
                .isEqualTo(withResults(frozenResult, foundNow));
    }

    private static PersonScope withResults(UUID... results) {
        return new PersonScope(
                1L, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(results));
    }

    /** A live store erases what it matches on every pass, so a grown selection keeps its receipt and its count. */
    @Test
    void shouldKeepTheReceiptOfALiveStoreWhoseSelectionGrew() {
        var frozenScope = new PersonScope(1L, List.of(), List.of(), List.of(), List.of(), List.of());
        when(scopes.resolve(1L, List.of())).thenReturn(frozenScope);
        var stores = List.of(store("live", false));
        when(registry.stores()).thenReturn(stores);
        when(registry.select(any())).thenReturn(Map.of("live", selection("b")));
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();
        var receipt = new PersonDataStoreReceipt(3, Instant.EPOCH, null);
        request.setCompletedJson(mapper.writeValueAsString(Map.of("live", receipt)));

        var rebuilt = PersonDataSelectionRebuild.rebuild(
                scopes, registry, mapper, request, frozenScope, Map.of("live", selection("a")));

        assertThat(rebuilt.get("live")).isEqualTo(selection("a", "b"));
        assertThat(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()))
                .containsExactly(Map.entry("live", receipt));
    }

    /**
     * After the identity stores ran, the account links none of its identities, so all of them count as added. The
     * resolver accepts at most 32 supplied identities, so Resume resolves them in groups.
     */
    @Test
    void shouldResolveMoreThan32AddedIdentitiesInGroupsWithinTheResolversLimit() {
        var identities = IntStream.range(0, 40)
                .mapToObj(n -> new PersonIdentity(7L, "subject-" + n, null))
                .toList();
        var frozenScope = new PersonScope(1L, identities, List.of(), List.of(), List.of(), List.of());
        when(scopes.resolve(1L, List.of()))
                .thenReturn(new PersonScope(1L, List.of(), List.of(), List.of(), List.of(), List.of()));
        when(scopes.resolve(1L, identities.subList(0, 32)))
                .thenReturn(
                        new PersonScope(1L, identities.subList(0, 32), List.of(), List.of(), List.of(100L), List.of()));
        when(scopes.resolve(1L, identities.subList(32, 40)))
                .thenReturn(new PersonScope(
                        1L, identities.subList(32, 40), List.of(), List.of(), List.of(200L), List.of()));
        when(registry.stores()).thenReturn(List.of());
        when(registry.select(any())).thenReturn(Map.of());
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();

        PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, request, frozenScope, Map.of());

        verify(scopes).resolve(1L, List.of());
        verify(scopes).resolve(1L, identities.subList(0, 32));
        verify(scopes).resolve(1L, identities.subList(32, 40));
        verify(scopes).forErasure(any());
        verifyNoMoreInteractions(scopes);
        var scope = mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class);
        assertThat(scope.identities()).isEqualTo(identities);
        assertThat(scope.outlineDocumentIds()).containsExactly(100L, 200L);
    }

    /** A request without an account resolves its supplied identities in the same groups. */
    @Test
    void shouldResolveTheIdentitiesOfARequestWithoutAnAccountInGroups() {
        var identities = IntStream.range(0, 33)
                .mapToObj(n -> new PersonIdentity(7L, "subject-" + n, null))
                .toList();
        var frozenScope = new PersonScope(null, identities, List.of(), List.of(), List.of(), List.of());
        when(scopes.resolve(null, identities.subList(0, 32)))
                .thenReturn(
                        new PersonScope(null, identities.subList(0, 32), List.of(), List.of(), List.of(), List.of()));
        when(scopes.resolve(null, identities.subList(32, 33)))
                .thenReturn(
                        new PersonScope(null, identities.subList(32, 33), List.of(), List.of(), List.of(), List.of()));
        when(registry.stores()).thenReturn(List.of());
        when(registry.select(any())).thenReturn(Map.of());
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();

        PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, request, frozenScope, Map.of());

        verify(scopes).resolve(null, identities.subList(0, 32));
        verify(scopes).resolve(null, identities.subList(32, 33));
        verify(scopes).forErasure(any());
        verifyNoMoreInteractions(scopes);
        var scope = mapper.readValue(Objects.requireNonNull(request.getScopeJson()), PersonScope.class);
        assertThat(scope.identities()).isEqualTo(identities);
    }

    /** A second Resume before the pass keeps the rows still unerased and adds only rows that no selection held. */
    @Test
    void shouldAddEachUnerasedRowOnceWhenAStoppedRequestIsResumedTwice() {
        var frozenScope = new PersonScope(1L, List.of(), List.of(), List.of(), List.of(), List.of());
        when(scopes.resolve(1L, List.of())).thenReturn(frozenScope);
        var stores = List.of(store("grew"), store("fresh"));
        when(registry.stores()).thenReturn(stores);
        when(registry.select(any())).thenReturn(Map.of("grew", selection("b", "c"), "fresh", selection("y")));
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();

        var rebuilt = PersonDataSelectionRebuild.rebuild(
                scopes,
                registry,
                mapper,
                request,
                frozenScope,
                Map.of("grew", unerased(selection("a", "b"), 40, "b"), "fresh", selection("x")));

        assertThat(rebuilt.get("grew")).isEqualTo(unerased(selection("a", "b", "c"), 40, "b", "c"));
        assertThat(rebuilt.get("fresh"))
                .as("a store without a receipt erases its whole selection")
                .isEqualTo(selection("x", "y"));
        var stored = mapper.readValue(
                Objects.requireNonNull(request.getSelectionsJson()),
                new TypeReference<Map<String, PersonDataSelection>>() {});
        assertThat(stored.get("grew"))
                .as("the unerased rows are stored with the selection")
                .isEqualTo(rebuilt.get("grew"));
    }

    private static PersonDataSelection unerased(PersonDataSelection selection, long erasedBefore, String... ids) {
        return new PersonDataSelection(
                selection.rows(),
                null,
                List.of(ids).stream()
                        .map(id -> new PersonDataSelection.RowKey(Map.of("id", id)))
                        .toList(),
                erasedBefore);
    }

    /** #5842: one line stands for all unconfirmed answers of a DM, so a newer count takes the older one's place. */
    @Test
    void shouldReplaceTheUnconfirmedLineOfADmWhoseCountChanged() {
        var rebuilt = rebuildReplies(
                "{}",
                replies("slack:T1/D1?after=1.1&answers=1", "slack:T1/D2?after=3.1&answers=1"),
                replies("slack:T1/D1?after=1.1&answers=2"));

        assertThat(rebuilt).isEqualTo(replies("slack:T1/D2?after=3.1&answers=1", "slack:T1/D1?after=1.1&answers=2"));
    }

    /** After the step, a later step can have dropped the proof that Slack refused an answer, so no line is new. */
    @Test
    void shouldAddNoUnconfirmedLineOnceTheStepOfTheRepliesHasPassed() {
        String reply = "slack:T1/D1/5.1?question=00000000-0000-0000-0000-000000000001";
        var rebuilt = rebuildReplies(
                mapper.writeValueAsString(
                        Map.of(SlackReplyDeletion.STORE, new PersonDataStoreReceipt(1, Instant.EPOCH, null))),
                replies("slack:T1/D1?after=1.1&answers=1"),
                replies(reply, "slack:T1/D1?after=1.1&answers=2"));

        assertThat(rebuilt).isEqualTo(replies("slack:T1/D1?after=1.1&answers=1", reply));
    }

    private PersonDataSelection rebuildReplies(
            String completed, PersonDataSelection frozen, PersonDataSelection current) {
        var frozenScope = new PersonScope(1L, List.of(), List.of(), List.of(), List.of(), List.of());
        when(scopes.resolve(1L, List.of())).thenReturn(frozenScope);
        var stores = List.of(store(SlackReplyDeletion.STORE, false));
        when(registry.stores()).thenReturn(stores);
        when(registry.select(any())).thenReturn(Map.of(SlackReplyDeletion.STORE, current));
        when(registry.counts(any())).thenReturn(Map.of());
        var request = new PersonDataRequest();
        request.setCompletedJson(completed);
        return Objects.requireNonNull(PersonDataSelectionRebuild.rebuild(
                        scopes, registry, mapper, request, frozenScope, Map.of(SlackReplyDeletion.STORE, frozen))
                .get(SlackReplyDeletion.STORE));
    }

    private static PersonDataSelection replies(String... locators) {
        return new PersonDataSelection(List.of(locators).stream()
                .map(locator -> new PersonDataSelection.RowKey(Map.of("workspace_id", "7", "locator", locator)))
                .toList());
    }

    private static PersonDataRegistry.Store store(String name) {
        return store(name, true);
    }

    private static PersonDataRegistry.Store store(String name, boolean stable) {
        return new PersonDataRegistry.Store(
                name, mock(DataOwner.class), new DataOwner.Policy(stable, false, false, false));
    }

    private static PersonDataSelection selection(String... ids) {
        return new PersonDataSelection(List.of(ids).stream()
                .map(id -> new PersonDataSelection.RowKey(Map.of("id", id)))
                .toList());
    }
}
