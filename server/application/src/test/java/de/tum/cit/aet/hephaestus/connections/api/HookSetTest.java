package de.tum.cit.aet.hephaestus.connections.api;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HookSetTest extends BaseUnitTest {

    /** A blank ID would match no delivery, and a removal would ask the provider for a hook without an ID. */
    @Test
    void shouldRefuseAHookWhoseProviderIdIsBlank() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new HookSet.Hook(UUID.randomUUID(), null, " ", null))
                .withMessage("A hook has the provider's id");
    }
}
