package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.FailureReason;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** {@link PersonDataRecoveryIntegrationTest} proves that a refused manifest stops the start and changes nothing. */
@Tag("unit")
class RecoveryManifestTest {

    private static final Instant NOW = Instant.parse("2026-12-24T00:00:00Z");

    // As application.yml configures the application's mapper.
    private final JsonMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    @Test
    void shouldReadTheFactsThatTheOperatorDeclares() {
        var manifest = read("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57,"endedBy":"ADMIN"}},
                 {"kind":"WORKSPACE_PURGED","recordedAt":"2026-01-01T00:00:01Z","refs":{"workspaceId":3}}]}
                """);

        assertThat(manifest.restorePoint()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(manifest.facts())
                .extracting(Replay::kind)
                .containsExactly(PrivacyJournalKind.MEMBERSHIP_ENDED, PrivacyJournalKind.WORKSPACE_PURGED);
        assertThat(manifest.facts().getFirst().refs())
                .isEqualTo(Map.of("workspaceId", 3L, "accountId", 57L, "endedBy", "ADMIN"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"2026-01-01T00:00:00.1234567Z\"",
                "1767225600.0000001",
                "1767225600",
                "\"1767225600\"",
                "\"1767225600.1234560001\""
            })
    void shouldRefuseARestorePointThatIsANumberOrFinerThanAMicrosecond(String point) {
        assertRefused("""
                {"version":6,"restorePoint":%s,"noLaterFacts":true,"facts":[]}
                """.formatted(point), FailureReason.RESTORE_POINT_FORMAT);
    }

    /** An earlier manifest lists erasures by kind. It cannot name every journal kind, so no list of it replays. */
    @ParameterizedTest
    @ValueSource(ints = {1, 4, 5})
    void shouldRefuseAnEarlierManifest(int version) {
        assertRefused("""
                {"version":%d,"workspacePurges":[],"disconnects":[],"restorePoint":"2026-01-01T00:00:00Z",
                 "noLaterErasures":true,"people":[]}
                """.formatted(version), FailureReason.MANIFEST_VERSION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"noLaterFacts\":false,\"facts\":[]", "\"noLaterFacts\":true"})
    void shouldRefuseAManifestThatDoesNotSayWhetherFactsFollowed(String facts) {
        assertRefused("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z",%s}
                """.formatted(facts), FailureReason.MANIFEST_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"""
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":0,"accountId":57,"endedBy":"ADMIN"}}]""", """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":0,"endedBy":"ADMIN"}}]""", """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57.9,"endedBy":"ADMIN"}}]""", """
                false,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":"57.9","endedBy":"ADMIN"}}]""", """
                true,[{"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57,"endedBy":"ADMIN"}}]""", """
                false,[{"kind":"NO_SUCH_KIND","refs":{"workspaceId":3}}]""", """
                false,[{"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3},
                 "recordedAt":"2999-01-01T00:00:00Z"}]"""})
    void shouldRefuseAFactThatRecoveryCannotApply(String noLaterFactsAndFacts) {
        String[] parts = noLaterFactsAndFacts.split(",", 2);
        assertRefused("""
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":%s,"facts":%s}
                """.formatted(parts[0], parts[1]), FailureReason.MANIFEST_INVALID);
    }

    private RecoveryManifest read(String json) {
        return RecoveryManifest.read(mapper, json.getBytes(StandardCharsets.UTF_8), NOW);
    }

    private void assertRefused(String json, FailureReason reason) {
        assertThatThrownBy(() -> read(json))
                .isInstanceOfSatisfying(
                        RecoveryManifest.Refused.class,
                        refused -> assertThat(refused.reason()).isEqualTo(reason))
                .as("a parser error can quote an identity")
                .hasNoCause();
    }
}
