package de.tum.cit.aet.hephaestus.platform.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.ExportRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Selected;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ExportRunnerTest extends BaseUnitTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Owner> calls = new ArrayList<>();
    private final Map<String, List<RowKey>> disclosed = new HashMap<>();
    private final List<DataOwner> owners = new ArrayList<>(
            Arrays.stream(Owner.values()).map(Source::new).toList().reversed());
    private final PersonScope scope = new PersonScope(42L, List.of(), List.of());

    private final Removals removals = mock(Removals.class);

    private ExportRunner runner() {
        var order = Arrays.stream(Owner.values())
                .map(owner -> new ErasureOrder.Step(owner, owner.name()))
                .toList();
        var scopes = mock(PersonDataScopeResolver.class);
        // The records of a given scope ask for no other.
        lenient().when(scopes.resolve(42L, List.of())).thenReturn(scope);
        return new ExportRunner(
                new PersonDataRegistry(owners, order),
                scopes,
                removals,
                mapper,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    @Test
    void shouldGiveTheNamedFieldsInOrderAndThenTheRecordsOfEveryStore() {
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                if (!(request instanceof Current)) return super.export(request);
                return Arrays.stream(PortableField.values())
                        .map(field -> new Section(field, mapper.createArrayNode()))
                        .toList();
            }
        });
        var file = runner().render(42);
        assertThat(file.propertyNames())
                .containsExactly(
                        "schemaVersion",
                        "generatedAt",
                        "leftOut",
                        "account",
                        "identities",
                        "workspaceMemberships",
                        "featureFlags",
                        "preferences",
                        "authEvents",
                        "aiChoice",
                        "notificationPreferences",
                        "passkeys",
                        "feedbackReceived",
                        "feedbackResponses",
                        "recurringFeedback",
                        "profile",
                        "conversationHistory",
                        "slackDirectMessages",
                        "personalMessages",
                        "capturedWork",
                        "boardReviewChecks",
                        "goals",
                        "planSteps",
                        "stores");
        assertThat(file.path("stores").propertyNames())
                .containsExactlyElementsOf(
                        Arrays.stream(Owner.values()).map(Owner::name).toList());
    }

    @Test
    void shouldAskEveryOwnerOnceAndGiveItOnlyItsOwnKeys() {
        runner().records(scope);
        assertThat(calls).containsExactlyElementsOf(ExportRunner.ORDER).containsExactlyInAnyOrder(Owner.values());
        assertThat(calls.getFirst()).isEqualTo(Owner.MENTORING);
        assertThat(calls.getLast()).isEqualTo(Owner.ACCOUNTS);
    }

    @Test
    void shouldLeaveOutARecordThatTheErasureOfAnotherPersonHolds() {
        when(removals.heldRows()).thenReturn(Map.of("REVIEWS", Set.of(row("held")), "WORK", Set.of(row("kept"))));
        runner().records(scope);
        assertThat(disclosed.get("REVIEWS"))
                .as("the key names the account of the check too, and a store holds only its own rows")
                .containsExactly(new RowKey(Map.of("id", "kept", "about_account_id", "42")));
        assertThat(disclosed.get("WORK")).containsExactly(new RowKey(Map.of("id", "held", "about_account_id", "42")));
        assertThat(disclosed.get("PLANS")).hasSize(2);
    }

    @Test
    void shouldRejectDuplicateSectionsAndMissingSections() {
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                if (request instanceof Current) return List.of();
                var section = super.export(request).getFirst();
                return List.of(section, section);
            }
        });
        assertThatIllegalStateException()
                .isThrownBy(() -> runner().records(scope))
                .withMessageContaining("Duplicate export section");
        assertThatIllegalStateException()
                .isThrownBy(() -> runner().render(42))
                .withMessageContaining("Incomplete export");
    }

    @Test
    void shouldAbortTheFileWhenAnOwnerFails() {
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                throw new IllegalStateException("read failed");
            }
        });
        assertThatIllegalStateException().isThrownBy(() -> runner().render(42)).withMessage("read failed");
        assertThatIllegalStateException()
                .isThrownBy(() -> runner().records(scope))
                .withMessage("read failed");
    }

    private static RowKey row(String id) {
        return new RowKey(Map.of("id", id));
    }

    private class Source implements DataOwner {
        private final Owner owner;

        Source(Owner owner) {
            this.owner = owner;
        }

        @Override
        public Owner owner() {
            return owner;
        }

        @Override
        public Map<String, Step> stores() {
            var step = mock(Step.class);
            // The registry asks for the stores only to check their names.
            lenient()
                    .when(step.select(scope))
                    .thenReturn(new PersonDataSelection(List.of(
                            new RowKey(Map.of("id", "held", "about_account_id", "42")),
                            new RowKey(Map.of("id", "kept", "about_account_id", "42")))));
            return Map.of(owner.name(), step);
        }

        @Override
        public List<Section> export(ExportRequest request) {
            calls.add(owner);
            if (request instanceof Current) return List.of();
            if (request instanceof Selected selected) {
                assertThat(selected.selections().keySet()).isEqualTo(stores().keySet());
                selected.selections().forEach((store, rows) -> disclosed.put(store, rows.rows()));
            }
            return List.of(new Section(owner.name(), mapper.createArrayNode()));
        }
    }
}
