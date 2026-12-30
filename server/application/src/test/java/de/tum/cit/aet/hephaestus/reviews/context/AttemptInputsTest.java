package de.tum.cit.aet.hephaestus.reviews.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.work.spi.CapturedCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.PlatformTransactionManager;

/** A copy counts only while its recorded files are the complete list that its receipt names. */
@Tag("unit")
class AttemptInputsTest {
    private static final AttemptInputs.RecordedFile ITEM =
            new AttemptInputs.RecordedFile("context/item.json", "a".repeat(64), "r--------");
    private static final AttemptInputs.RecordedFile DIFF =
            new AttemptInputs.RecordedFile("context/diff.patch", "b".repeat(64), "r--------");

    @TempDir
    Path root;

    private final ReviewAttemptInputRepository rows = mock(ReviewAttemptInputRepository.class);
    private final AttemptInputs inputs =
            new AttemptInputs(rows, mock(CapturedCheckouts.class), mock(PlatformTransactionManager.class));
    private final ReviewJob job = RuntimeReviewTestData.job();

    @Test
    void shouldFailTheCaptureWhenAFileIsNotRecorded() throws Exception {
        Path file = Files.writeString(root.resolve("item.json"), "{}");
        when(rows.record(anyLong(), any(), any(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> inputs.record(
                        1L, UUID.randomUUID(), UUID.randomUUID(), Map.of("context/item.json", file), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not recorded");
    }

    @Test
    void shouldListTheFilesOnlyWhenTheyAreTheCompleteListOfTheReceipt() {
        String digest = AttemptInputs.digest(List.of(ITEM, DIFF));

        recorded(digest, ITEM, DIFF);
        assertThat(inputs.list(job)).containsExactly(ITEM, DIFF);

        recorded(digest, ITEM);
        assertIncomplete();
        recorded(digest, ITEM, new AttemptInputs.RecordedFile(DIFF.path(), "c".repeat(64), DIFF.permissions()));
        assertIncomplete();
        recorded(digest, ITEM, new AttemptInputs.RecordedFile(DIFF.path(), DIFF.sha256(), "r-x------"));
        assertIncomplete();
        recorded(null, ITEM, DIFF);
        assertIncomplete();
    }

    private void assertIncomplete() {
        assertThatThrownBy(() -> inputs.list(job))
                .isInstanceOfSatisfying(
                        CheckoutUnverifiedException.class,
                        failure -> assertThat(failure.reason()).isEqualTo(CheckoutUnverifiedException.Reason.MISMATCH));
    }

    private void recorded(@Nullable String digest, AttemptInputs.RecordedFile... files) {
        when(rows.findFiles(job.getWorkspaceId(), job.getId()))
                .thenReturn(List.of(files).stream()
                        .<ReviewAttemptInputRepository.File>map(file -> new Row(file, digest))
                        .toList());
    }

    private record Row(
            AttemptInputs.RecordedFile file, @Nullable String listDigest) implements ReviewAttemptInputRepository.File {
        @Override
        public String getPath() {
            return file.path();
        }

        @Override
        public String getSha256() {
            return file.sha256();
        }

        @Override
        public String getPermissions() {
            return file.permissions();
        }

        @Override
        public int getBytes() {
            return 0;
        }

        @Override
        public @Nullable String getListDigest() {
            return listDigest;
        }
    }
}
