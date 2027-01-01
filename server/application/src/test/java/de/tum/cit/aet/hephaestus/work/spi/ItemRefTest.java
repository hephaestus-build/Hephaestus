package de.tum.cit.aet.hephaestus.work.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ItemRefTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({
        "GITHUB,github.issue",
        "GITHUB,github.pull_request",
        "GITLAB,gitlab.work_item",
        "GITLAB,gitlab.merge_request",
        "SLACK,chat.thread",
        "OUTLINE,docs.document"
    })
    void shouldRequireTheOwningToolAndAnEntireImportPin(String tool, String name) {
        var kind = new ItemKind(name);
        var identity = new ItemRef(1, 2, kind, tool, null, null, null, null);
        var pinned = new ItemRef(1, 2, kind, tool, 3L, 4L, 5L, null);
        assertThat(pinned).isNotEqualTo(identity).isNotEqualTo(new ItemRef(1, 2, kind, tool, 3L, 4L, 6L, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, kind, "OTHER", null, 4L, 5L, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, kind, tool, null, 4L, null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, kind, tool, null, null, 5L, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, kind, tool, 3L, null, null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> ItemRef.submission(1, 2, kind, 5L));
    }

    @Test
    void shouldKeepSubmissionsSeparateFromImports() {
        var board = new ItemKind(ItemKind.CAPTURED_BOARD);
        assertThat(ItemRef.submission(1, 2, board, 3).submissionId()).isEqualTo(3L);
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, board, "FIGMA", null, 4L, 5L, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, board, null, null, 4L, 5L, 3L));
    }
}
