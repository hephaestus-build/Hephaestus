package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a fact about a removed repository may name: a stopped project's native ID comes with its item. */
class PrivacyJournalRepositoryRemovalReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.REPOSITORY_REMOVED;
    private static final Instant THROUGH = Instant.parse("2026-01-03T00:05:00Z");

    @Test
    void shouldAdmitAStoppedProjectWithOrWithoutItsNativeIdAndConnectionAndTheOtherShapes() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 6L, "connectionId", 8L),
                // A fact that an earlier release recorded has no connection, or no native ID either.
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 6L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L),
                Map.of("workspaceId", 3L, "repositoryId", 4L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "copiesErasedThrough", THROUGH),
                Map.of("workspaceId", 3L, "monitorId", 7L, "copiesErasedThrough", THROUGH),
                Map.of("workspaceId", 3L, "monitorId", 7L))) {
            assertThatCode(() -> PrivacyJournalReferences.validate(KIND, references))
                    .as(references.toString())
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void shouldRefuseANativeIdOrAConnectionThatIsNotAPositiveNumberOrHasNoItem() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 0L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", "6"),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "nativeId", 6L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "copiesErasedThrough", THROUGH),
                Map.of("workspaceId", 3L, "monitorId", 7L, "nativeId", 6L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 6L, "connectionId", 0L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "connectionId", 8L),
                Map.of("workspaceId", 3L, "monitorId", 7L, "connectionId", 8L))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, references))
                    .as(references.toString())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
