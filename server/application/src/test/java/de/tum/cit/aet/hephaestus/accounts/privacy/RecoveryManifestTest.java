package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.FailureReason;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRecovery.Replay;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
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
    void shouldCountAReceiptOnceAndRefuseItForAnotherOrganization() {
        String json = """
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"entryId":"0d6c8f2a-5b41-4e93-a7c0-2f9b1d4e6a58","organizationId":2,"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3}},
                 {"entryId":"0d6c8f2a-5b41-4e93-a7c0-2f9b1d4e6a58","organizationId":%d,"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3}}]}
                """;
        assertThat(read(json.formatted(2)).facts().get(2L)).hasSize(1);
        assertRefused(json.formatted(7), FailureReason.MANIFEST_INVALID);
    }

    @Test
    void identicalFactsInDifferentOrganizationsHaveSeparateReceipts() {
        var manifest = read("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"organizationId":2,"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3}},
                 {"organizationId":7,"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3}}]}
                """);
        assertThat(Objects.requireNonNull(manifest.facts().get(2L)).getFirst().entryId())
                .isNotEqualTo(Objects.requireNonNull(manifest.facts().get(7L))
                        .getFirst()
                        .entryId());
        assertRefused("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"organizationId":2,"kind":"ORGANIZATION_ERASED","refs":{"organizationId":7}}]}
                """, FailureReason.MANIFEST_INVALID);
    }

    @Test
    void shouldReadTheFactsThatTheOperatorDeclares() {
        var manifest = read("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
                 {"organizationId":1,"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57,"endedBy":"ADMIN"}},
                 {"organizationId":1,"kind":"WORKSPACE_PURGED","recordedAt":"2026-01-01T00:00:01Z","refs":{"workspaceId":3}}]}
                """);

        assertThat(manifest.restorePoint()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(manifest.facts().get(1L))
                .extracting(Replay::kind)
                .containsExactly(PrivacyJournalKind.MEMBERSHIP_ENDED, PrivacyJournalKind.WORKSPACE_PURGED);
        assertThat(Objects.requireNonNull(manifest.facts().get(1L)).getFirst().refs())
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
                {"version":1,"restorePoint":%s,"noLaterFacts":true,"facts":[]}
                """.formatted(point), FailureReason.RESTORE_POINT_FORMAT);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "\"organizationId\":null,",
                "\"organizationId\":0,",
                "\"organizationId\":-1,",
                "\"organizationId\":1.5,",
                "\"organizationId\":\"7\",",
                "\"organizationId\":9223372036854775808,"
            })
    void shouldRequireAnOrganizationForEachFact(String owner) {
        assertRefused("""
            {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":false,"facts":[
            {%s"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3}}]}
            """.formatted(owner), FailureReason.MANIFEST_INVALID);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4, 5, 6})
    void shouldRefuseOtherManifestVersions(int version) {
        assertRefused("""
                {"version":%d,"workspacePurges":[],"disconnects":[],"restorePoint":"2026-01-01T00:00:00Z",
                 "noLaterErasures":true,"people":[]}
                """.formatted(version), FailureReason.MANIFEST_VERSION);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"noLaterFacts\":false,\"facts\":[]", "\"noLaterFacts\":true"})
    void shouldRefuseAManifestThatDoesNotSayWhetherFactsFollowed(String facts) {
        assertRefused("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z",%s}
                """.formatted(facts), FailureReason.MANIFEST_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"""
                false,[{"organizationId":1,"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":0,"accountId":57,"endedBy":"ADMIN"}}]""", """
                false,[{"organizationId":1,"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":0,"endedBy":"ADMIN"}}]""", """
                false,[{"organizationId":1,"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57.9,"endedBy":"ADMIN"}}]""", """
                false,[{"organizationId":1,"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":"57.9","endedBy":"ADMIN"}}]""", """
                true,[{"organizationId":1,"kind":"MEMBERSHIP_ENDED","refs":{"workspaceId":3,"accountId":57,"endedBy":"ADMIN"}}]""", """
                false,[{"organizationId":1,"kind":"NO_SUCH_KIND","refs":{"workspaceId":3}}]""", """
                false,[{"organizationId":1,"kind":"WORKSPACE_PURGED","refs":{"workspaceId":3},
                 "recordedAt":"2999-01-01T00:00:00Z"}]"""})
    void shouldRefuseAFactThatRecoveryCannotApply(String noLaterFactsAndFacts) {
        String[] parts = noLaterFactsAndFacts.split(",", 2);
        assertRefused("""
                {"version":1,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":%s,"facts":%s}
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
