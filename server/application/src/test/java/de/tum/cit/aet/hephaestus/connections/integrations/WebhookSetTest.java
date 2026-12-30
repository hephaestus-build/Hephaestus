package de.tum.cit.aet.hephaestus.connections.integrations;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
}
