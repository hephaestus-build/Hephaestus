package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class ProviderResourceIdentityTest {
    /** Rows store these values. With another value, a connection does not find the removal that waits for its resource. */
    @ParameterizedTest
    @CsvSource({
        "INSTALLATION, 03f837ea33a7bd7b48c297b0a2ead8603e4cc371dd9ffbbb84e4e013fed1aee8",
        "GROUP_HOOK, ac29920ae6a82b686c5a51a7878697d2494338849ea260d77370652179b4cb69",
        "PROJECT_HOOK, 8a3eb4b2ba80a050d015cc5cfc57c90b0efd976e96c301d890046d4927cd7fa9",
        "BOT_TOKEN, 8c3ad3cfc6bbd321f22daad9bb205b3ca63f752826f095d4283217c2739e284e",
        "BOT_USER, 677e908fb9c8af782d5377902aec4c679a002ee78f9d427e5444434dc1f1d0e6",
        "SUBSCRIPTION, 90cda2f5f821482def3a13531a55bee5781d29d29fa9bd78bd291a646f03e9e3",
        "REGISTRATION, c88cdcbd737a97f92f3bac5b660f1156fa28fb16e0d02b5a24793d023768a870"
    })
    void shouldKeepTheStoredIdentityOfEachType(ResourceType type, String identity) {
        assertThat(resource("https://provider.example.test", "group-one", "same-id", type)
                        .identity())
                .isEqualTo(identity);
    }

    @Test
    void anUpstreamIdCannotCollideAcrossOriginsParentsOrResourceKinds() {
        var base = resource("https://provider.example.test", "group-one", "same-id", ResourceType.GROUP_HOOK);
        assertThat(base.identity())
                .isNotEqualTo(resource("https://other.example.test", "group-one", "same-id", ResourceType.GROUP_HOOK)
                        .identity())
                .isNotEqualTo(resource(base.origin(), "group-two", "same-id", ResourceType.GROUP_HOOK)
                        .identity())
                .isNotEqualTo(resource(base.origin(), "group-one", "same-id", ResourceType.REGISTRATION)
                        .identity());
    }

    @Test
    void aProviderReplyCannotTurnAnUnknownCreationIntoACompletedRemoval() {
        var registration = new ProviderResourceOperation(
                resource("https://provider.example.test", "group", "marker", ResourceType.REGISTRATION), Instant.EPOCH);
        assertThatThrownBy(() -> registration.transition(ProviderResourceOperationState.PENDING, Instant.EPOCH))
                .isInstanceOf(IllegalStateException.class);
        assertThat(registration.getState()).isEqualTo(ProviderResourceOperationState.REGISTERING);
    }

    @Test
    void aRemovalMustBeDispatchedBeforeItCanAwaitConfirmation() {
        var removal = new ProviderResourceOperation(
                resource("https://provider.example.test", "group", "hook", ResourceType.GROUP_HOOK), Instant.EPOCH);
        assertThatThrownBy(
                        () -> removal.transition(ProviderResourceOperationState.AWAITING_CONFIRMATION, Instant.EPOCH))
                .isInstanceOf(IllegalStateException.class);
        removal.transition(ProviderResourceOperationState.CHECKING, Instant.EPOCH);
        removal.transition(ProviderResourceOperationState.DISPATCHING, Instant.EPOCH);
        removal.transition(ProviderResourceOperationState.AWAITING_CONFIRMATION, Instant.EPOCH.plusSeconds(1));
        assertThat(removal.getState()).isEqualTo(ProviderResourceOperationState.AWAITING_CONFIRMATION);
    }

    @Test
    void shouldBackOffEachUnfinishedAttemptToAnHourlyCap() {
        for (var state : List.of(
                ProviderResourceOperationState.PENDING,
                ProviderResourceOperationState.AWAITING_CONFIRMATION,
                ProviderResourceOperationState.NEEDS_AUTHORIZATION)) {
            var row = new ProviderResourceOperation(
                    resource("https://provider.example.test", "group", "hook", ResourceType.GROUP_HOOK), Instant.EPOCH);
            Instant now = Instant.EPOCH;
            for (long delay : new long[] {60, 120, 240, 480, 960, 1920, 3600, 3600}) {
                row.transition(ProviderResourceOperationState.CHECKING, now);
                row.transition(state, now);
                assertThat(row.getNextAttemptAt()).isEqualTo(now.plusSeconds(delay));
                now = row.getNextAttemptAt();
            }
        }
    }

    private static ProviderResource resource(String origin, String parent, String id, ResourceType type) {
        return new ProviderResource(IntegrationKind.GITLAB, origin, type, parent, id, null);
    }
}
