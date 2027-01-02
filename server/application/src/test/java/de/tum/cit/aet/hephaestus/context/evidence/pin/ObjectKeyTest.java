package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.testconfig.TestSystemSecrets;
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
        assertThat(key.get(store, 7, id, version, bytes.length)).isEqualTo(bytes);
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

    @Test
    void sealsOnlyForTheAddressAndRotatesWithoutChangingTheObject() {
        var before = TestSystemSecrets.systemSecrets(TestSystemSecrets.DEFAULT_KEY);
        var both = TestSystemSecrets.systemSecretsWithPrior("r".repeat(32), TestSystemSecrets.DEFAULT_KEY);
        var after = TestSystemSecrets.systemSecrets("r".repeat(32));
        var key = ObjectKey.generate();
        var id = UUID.randomUUID();
        var sealed = key.seal(before, 7, id);
        assertThat(sealed).hasSize(65);
        assertThat(both.isSealedWithActiveKey(sealed)).isFalse();
        assertThatThrownBy(() -> ObjectKey.open(before, 8, id, sealed)).isInstanceOf(EncryptionException.class);
        assertThatThrownBy(() -> ObjectKey.open(before, 7, UUID.randomUUID(), sealed))
                .isInstanceOf(EncryptionException.class);
        assertThatThrownBy(() -> ObjectKey.open(after, 7, id, sealed)).isInstanceOf(EncryptionException.class);
        var store = new InMemoryEvidenceObjects();
        var bytes = "a".repeat(200).getBytes(StandardCharsets.UTF_8);
        var version = key.put(store, 7, id, bytes);
        var rotated = ObjectKey.open(both, 7, id, sealed).seal(both, 7, id);
        assertThat(after.isSealedWithActiveKey(rotated)).isTrue();
        assertThat(ObjectKey.open(after, 7, id, rotated).get(store, 7, id, version, bytes.length))
                .isEqualTo(bytes);
    }
}
