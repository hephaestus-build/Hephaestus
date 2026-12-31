package de.tum.cit.aet.hephaestus.agentruns.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ProvenanceDigestTest extends BaseUnitTest {

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void sha256Hex_matchesKnownVector() {
        // Pins the algorithm and its wire format: SHA-256("abc") is a published test vector (FIPS 180-2).
        assertThat(ProvenanceDigest.sha256Hex(bytes("abc")))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
