package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WebhookSetTest extends BaseUnitTest {

    /** A blank ID would match no delivery, and a removal would ask the provider for a webhook without an ID. */
    @Test
    void shouldRefuseAHookWhoseProviderIdIsBlank() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new WebhookSet.Hook(UUID.randomUUID(), null, " ", null))
                .withMessage("A webhook has the provider's id");
    }

    @Test
    void deselectingOneFileRejectsItsOldEventsWithoutRevokingItsNeighbour() {
        var file = new WebhookSet.Hook(UUID.randomUUID(), null, "1", null, "file:a:FILE_UPDATE");
        var other = new WebhookSet.Hook(UUID.randomUUID(), null, "2", null, "file:b:FILE_COMMENT");
        var set =
                new WebhookSet(UUID.randomUUID(), WebhookSet.Target.SUBSCRIPTION, "registration", List.of(file, other));
        assertThat(set.single()).isEmpty();
        assertThat(set.admits("1", "wrong")).isFalse();
        assertThat(set.admits("1", "registration")).isTrue();
        var remaining = set.without(file::equals);
        assertThat(remaining.admits("1", "registration")).isFalse();
        assertThat(remaining.admits("2", "registration")).isTrue();
        var reconnected = new WebhookSet(UUID.randomUUID(), WebhookSet.Target.SUBSCRIPTION, "next", List.of(other));
        assertThat(reconnected.admits("2", "registration")).isFalse();
        assertThat(remaining.without(other::equals)).isEqualTo(WebhookSet.NONE);
    }

    @Test
    void subscriptionsCannotCollideByIdOrNameOrUseAnotherTarget() {
        var file = new WebhookSet.Hook(UUID.randomUUID(), null, "1", null, "file:a:FILE_UPDATE");
        var duplicate = new WebhookSet.Hook(UUID.randomUUID(), null, "2", null, file.subscription());
        var other = new WebhookSet.Hook(UUID.randomUUID(), null, "1", null, "file:b:FILE_UPDATE");
        var unnamed = new WebhookSet.Hook(UUID.randomUUID(), null, "3", null);
        for (var clash : List.of(duplicate, other, unnamed, file)) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new WebhookSet(
                            UUID.randomUUID(), WebhookSet.Target.SUBSCRIPTION, "route", List.of(file, clash)));
        }
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new WebhookSet(UUID.randomUUID(), WebhookSet.Target.GROUP, null, List.of(file)));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> new WebhookSet(UUID.randomUUID(), WebhookSet.Target.SUBSCRIPTION, null, List.of(file)));
    }
}
