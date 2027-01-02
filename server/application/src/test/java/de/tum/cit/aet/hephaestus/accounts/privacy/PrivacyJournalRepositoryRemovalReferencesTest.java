package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A removed repository is a monitor, or a stopped project with its item and its connection. */
class PrivacyJournalRepositoryRemovalReferencesTest extends BaseUnitTest {

    private static final PrivacyJournalKind KIND = PrivacyJournalKind.REPOSITORY_REMOVED;

    @Test
    void shouldAdmitAMonitorAndAStoppedProjectWithOrWithoutItsNativeId() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 6L, "connectionId", 8L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "connectionId", 8L),
                Map.of("workspaceId", 3L, "monitorId", 7L))) {
            assertThatCode(() -> PrivacyJournalReferences.validate(KIND, references))
                    .as(references.toString())
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void shouldRefuseAStoppedProjectWithoutItsItemOrItsConnectionAndAMonitorWithEither() {
        for (Map<String, Object> references : List.<Map<String, Object>>of(
                Map.of("workspaceId", 3L),
                Map.of("workspaceId", 3L, "repositoryId", 4L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 6L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "nativeId", 6L, "connectionId", 8L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 0L, "connectionId", 8L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", "6", "connectionId", 8L),
                Map.of("workspaceId", 3L, "repositoryId", 4L, "itemId", 5L, "nativeId", 6L, "connectionId", 0L),
                Map.of("workspaceId", 3L, "monitorId", 7L, "nativeId", 6L),
                Map.of("workspaceId", 3L, "monitorId", 7L, "connectionId", 8L))) {
            assertThatThrownBy(() -> PrivacyJournalReferences.validate(KIND, references))
                    .as(references.toString())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
