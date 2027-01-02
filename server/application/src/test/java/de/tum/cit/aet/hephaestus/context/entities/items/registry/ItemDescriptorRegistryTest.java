package de.tum.cit.aet.hephaestus.context.entities.items.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ItemDescriptorRegistryTest extends BaseUnitTest {
    private final ItemDescriptorRegistry registry = new ItemDescriptorRegistry(List.of(), ToolManifests.all());

    @Test
    void shouldRefuseAnUnknownKindBeforeAuthoring() {
        var kind = new ItemKind("custom.work");
        assertThatThrownBy(() -> registry.require(kind)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "github.issue,issue",
        "gitlab.work_item,issue",
        "github.pull_request,pull_request",
        "gitlab.merge_request,pull_request",
        "outline.document,document",
        "slack.thread,thread",
        "figma.file,design",
        "figma.board,design",
        "custom.work,custom.work"
    })
    void shouldSelectPracticesByTheCommonKindThatTheToolDeclares(String nativeKind, String common) {
        assertThat(registry.common(new ItemKind(nativeKind))).isEqualTo(common);
    }
}
