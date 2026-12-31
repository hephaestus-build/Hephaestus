package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Current;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.ExportRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Frozen;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ExportRunnerTest extends BaseUnitTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<Owner> calls = new ArrayList<>();
    private final List<DataOwner> owners = new ArrayList<>(
            Arrays.stream(Owner.values()).map(Source::new).toList().reversed());
    private final PersonScope scope = new PersonScope(42L, List.of(), List.of());

    private JsonNode render(DataOwner.ExportRequest request, @Nullable Instant deliveredAt) {
        var order = Arrays.stream(Owner.values())
                .map(owner -> new ErasureOrder.Step(owner, owner.name()))
                .toList();
        return new ExportRunner(
                        new PersonDataRegistry(owners, order), mapper, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
                .render(request, deliveredAt);
    }

    @Test
    void shouldKeepAllPortableFieldNamesAndTheirOrderInTheFile() {
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                return Arrays.stream(PortableField.values())
                        .map(field -> new Section(field, mapper.createArrayNode()))
                        .toList();
            }
        });
        var file = render(new Current(42), null);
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
                        "feedbackReceived",
                        "feedbackResponses",
                        "feedbackCalls",
                        "personalGoal",
                        "personalGoalWorkspace",
                        "mentorProfile",
                        "mentorHistory",
                        "slackPersonalContext",
                        "capturedWork",
                        "boardReviewObservations",
                        "mentoringPlanMilestones");
    }

    @Test
    void shouldAskEveryOwnerOnceAndGiveItOnlyItsOwnKeys() {
        var result = render(new Frozen(scope, Map.of("WORK", new PersonDataSelection(List.of()))), Instant.EPOCH);
        assertThat(calls).containsExactlyElementsOf(ExportRunner.ORDER).containsExactlyInAnyOrder(Owner.values());
        assertThat(calls.getFirst()).isEqualTo(Owner.MENTOR);
        assertThat(calls.getLast()).isEqualTo(Owner.ACCOUNTS);
        assertThat(result.path("stores").size()).isEqualTo(Owner.values().length);
        assertThat(result.path("deliveredAt").asString()).isEqualTo(Instant.EPOCH.toString());
    }

    @Test
    void shouldRefuseAnUnclaimedKeyBeforeReadingRecords() {
        var unknown = new Frozen(scope, Map.of("unknown", new PersonDataSelection(List.of())));
        assertThatIllegalStateException().isThrownBy(() -> render(unknown, null));
        assertThat(calls).isEmpty();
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
                .isThrownBy(() -> render(new Frozen(scope, Map.of()), null))
                .withMessageContaining("Duplicate export section");
        assertThatIllegalStateException()
                .isThrownBy(() -> render(new Current(42), null))
                .withMessageContaining("Incomplete export");
    }

    @Test
    void shouldAbortBothDocumentsWhenAnOwnerFails() {
        owners.set(0, new Source(owners.getFirst().owner()) {
            @Override
            public List<Section> export(ExportRequest request) {
                throw new IllegalStateException("read failed");
            }
        });
        for (var request : List.of(new Current(42), new Frozen(scope, Map.of()))) {
            calls.clear();
            assertThatIllegalStateException()
                    .isThrownBy(() -> render(request, null))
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
        public Map<String, Policy> stores() {
            return Map.of(owner.name(), new Policy(true, false, false));
        }

        @Override
        public Found find(Search search) {
            throw new AssertionError("An export selects nothing");
        }

        @Override
        public Result erase(Removal removal) {
            throw new AssertionError("An export erases nothing");
        }

        @Override
        public List<Section> export(ExportRequest request) {
            calls.add(owner);
            if (request instanceof Current) return List.of();
            if (request instanceof Frozen frozen)
                assertThat(frozen.selections().keySet()).isEqualTo(stores().keySet());
            return List.of(new Section(owner.name(), mapper.createArrayNode()));
        }
    }
}
