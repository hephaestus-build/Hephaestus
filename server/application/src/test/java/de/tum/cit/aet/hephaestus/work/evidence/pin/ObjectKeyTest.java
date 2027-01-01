package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ObjectKeyTest {
    @Test
    void requiresTheOriginalKeyAndAddressEvenWhenTheBucketStillHasTheObject() {
        var store = new InMemoryEvidenceObjects();
        var key = ObjectKey.generate();
        var id = UUID.randomUUID();
        var bytes = "a private conversation".getBytes(StandardCharsets.UTF_8);
        var version = key.put(store, 7, id, bytes);
        var sealed = store.get(7, id, version, bytes.length + 28);
        assertThat(new String(sealed, StandardCharsets.UTF_8)).doesNotContain("private conversation");
        assertThat(new ObjectKey(key.encoded()).get(store, 7, id, version, bytes.length))
                .isEqualTo(bytes);
        assertThatThrownBy(() -> ObjectKey.generate().get(store, 7, id, version, bytes.length))
                .isInstanceOf(IllegalStateException.class);
        store.put(8, id, sealed);
        assertThatThrownBy(() -> key.get(store, 8, id, version, bytes.length))
                .isInstanceOf(IllegalStateException.class);
        sealed[10] ^= 1;
        store.put(7, id, sealed);
        assertThatThrownBy(() -> key.get(store, 7, id, version, bytes.length))
                .isInstanceOf(IllegalStateException.class);
    }
}
