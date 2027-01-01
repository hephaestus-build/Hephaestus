package de.tum.cit.aet.hephaestus.context.commands.action;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DeliveryKeysTest {
    @Test
    void scopesEmailKeysToTheWorkspaceOrInstance() {
        assertThat(DeliveryKeys.fromIdempotencyKey("email", 7L, "abc"))
                .isEqualTo("email:v1:779bd3d91a51e27d808f48442d947d921664ab5f");
        assertThat(DeliveryKeys.fromIdempotencyKey("email", null, "abc"))
                .isEqualTo("email:v1:6d8b6984eaedb80f2a31c2c1887da69f1704f065");
    }
}
