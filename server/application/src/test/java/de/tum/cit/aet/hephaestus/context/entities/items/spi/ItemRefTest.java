package de.tum.cit.aet.hephaestus.context.entities.items.spi;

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
        "SLACK,slack.thread",
        "OUTLINE,outline.document"
    })
    void shouldKeepTheSelectedConnectionAndDeriveTheToolFromTheKind(String tool, String name) {
        var kind = new ItemKind(name);
        var identity = new ItemRef(1, 2, kind, null);
        var selected = new ItemRef(1, 2, kind, 4L);
        assertThat(selected.sourceTool()).isEqualTo(tool);
        assertThat(selected).isNotEqualTo(identity).isNotEqualTo(new ItemRef(1, 2, kind, 6L));
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, kind, 0L));
    }

    @Test
    void shouldKeepSubmissionsSeparateFromImports() {
        var board = new ItemKind(ItemKind.CAPTURED_BOARD);
        assertThat(new ItemRef(1, 2, board, null).sourceTool()).isNull();
        assertThatIllegalArgumentException().isThrownBy(() -> new ItemRef(1, 2, board, 4L));
    }
}
