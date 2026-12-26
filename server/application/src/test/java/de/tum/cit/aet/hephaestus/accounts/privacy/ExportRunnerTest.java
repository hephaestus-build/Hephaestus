package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.ExportRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Frozen;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class ExportRunnerTest extends BaseUnitTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Owner> calls = new ArrayList<>();
    private final List<DataOwner> owners = new ArrayList<>();
    private final PersonDataRegistry registry = mock(PersonDataRegistry.class);
    private final PersonScope scope = new PersonScope(42L, List.of(), List.of());

    private ExportRunner runner() {
        var stores = new ArrayList<PersonDataContributor>();
        for (var id : Owner.values()) {
            var store = mock(PersonDataContributor.class);
            when(store.store()).thenReturn(id.name());
            stores.add(store);
            owners.add(new Source(id));
        }
        Collections.reverse(owners);
        when(registry.stores()).thenReturn(stores);
        return new ExportRunner(owners, registry, mapper, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
    }

    @Test
    void shouldKeepAllPortableFieldNamesAndTheirOrderInTheFile() {
        var runner = runner();
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                return Arrays.stream(PortableField.values())
                        .map(field -> new Section(field, mapper.createArrayNode()))
                        .toList();
            }
        });
        var file = runner.render(new Current(42), null);
        assertThat(file.propertyNames())
                .containsExactly(
                        "schemaVersion",
                        "generatedAt",
                        "account",
                        "identities",
                        "workspaceMemberships",
                        "featureFlags",
                        "preferences",
                        "authEvents",
                        "aiChoice",
                        "notificationPreferences",
                        "passkeys",
                        "conversationMessages",
                        "teamMessages",
                        "feedbackReceived",
                        "feedbackResponses",
                        "personalGoal",
                        "personalGoalWorkspace",
                        "slackPersonalContext",
                        "capturedWork",
                        "privateReviewObservations",
                        "mentoringPlanMilestones");
    }

    @Test
    void shouldAskEveryOwnerOnceAndGiveItOnlyItsOwnKeys() {
        var runner = runner();
        var result =
                runner.render(new Frozen(scope, Map.of("WORK", new PersonDataSelection(List.of()))), Instant.EPOCH);
        assertThat(calls).containsExactlyElementsOf(ExportRunner.ORDER).containsExactlyInAnyOrder(Owner.values());
        assertThat(calls.getFirst()).isEqualTo(Owner.MENTOR);
        assertThat(calls.getLast()).isEqualTo(Owner.ACCOUNTS);
        assertThat(result.path("stores").size()).isEqualTo(Owner.values().length);
        assertThat(result.path("deliveredAt").asString()).isEqualTo(Instant.EPOCH.toString());
    }

    @Test
    void shouldRefuseAnUnclaimedKeyBeforeReadingRecords() {
        var runner = runner();
        var unknown = new Frozen(scope, Map.of("unknown", new PersonDataSelection(List.of())));
        assertThatIllegalStateException().isThrownBy(() -> runner.render(unknown, null));
        assertThat(calls).isEmpty();
    }

    @Test
    void shouldRefuseAnAbsentOwnerBeforeReadingRecords() {
        var runner = runner();
        owners.removeFirst();
        assertThatIllegalStateException().isThrownBy(() -> runner.render(new Current(42), null));
        assertThat(calls).isEmpty();
    }

    @Test
    void shouldRejectTwoOwnersOfAStoreBeforeReadingRecords() {
        var runner = runner();
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public Set<String> stores() {
                return Set.of(Owner.MENTOR.name());
            }
        });
        assertThatIllegalStateException()
                .isThrownBy(() -> runner.render(new Frozen(scope, Map.of()), null))
                .withMessageContaining("Duplicate owner");
        assertThat(calls).isEmpty();
    }

    @Test
    void shouldRejectDuplicateSectionsAndMissingSections() {
        var runner = runner();
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                if (request instanceof Current) return List.of();
                var section = super.export(request).getFirst();
                return List.of(section, section);
            }
        });
        assertThatIllegalStateException()
                .isThrownBy(() -> runner.render(new Frozen(scope, Map.of()), null))
                .withMessageContaining("Duplicate export section");
        assertThatIllegalStateException()
                .isThrownBy(() -> runner.render(new Current(42), null))
                .withMessageContaining("Incomplete export");
    }

    @Test
    void shouldAbortBothDocumentsWhenAnOwnerFails() {
        var runner = runner();
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                throw new IllegalStateException("read failed");
            }
        });
        for (var request : List.of(new Current(42), new Frozen(scope, Map.of()))) {
            calls.clear();
            assertThatIllegalStateException()
                    .isThrownBy(() -> runner.render(request, null))
                    .withMessage("read failed");
            assertThat(calls).hasSize(Owner.values().length - 1);
        }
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
        public Set<String> stores() {
            return Set.of(owner.name());
        }

        @Override
        public List<Section> export(ExportRequest request) {
            calls.add(owner);
            if (request instanceof Current) return List.of();
            if (request instanceof Frozen frozen)
                assertThat(frozen.selections().keySet()).isEqualTo(stores());
            return List.of(new Section(owner.name(), mapper.createArrayNode()));
        }
    }
}
