package de.tum.cit.aet.hephaestus.learning.version.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.testconfig.ToolManifests;
import jakarta.validation.ConstraintValidatorContext;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ValidPracticeKindTest {
    @Test
    void acceptsOnlyTheNamesAReviewCanMatch() {
        var items = new ItemDescriptorRegistry(
                List.of(
                        descriptor(ItemKind.GITHUB_PULL_REQUEST, true),
                        descriptor(ItemKind.GITLAB_MERGE_REQUEST, true),
                        descriptor(ItemKind.DOCUMENT, true),
                        descriptor("notebook.note", true),
                        descriptor("notebook.book", false)),
                ToolManifests.all());
        var validator = new ValidPracticeKind.Validator(items);
        var context = mock(ConstraintValidatorContext.class);
        for (String name : List.of("pull_request", "document", "notebook.note"))
            assertThat(validator.isValid(name, context)).as(name).isTrue();
        for (String name : List.of(
                "github.pull_request",
                "gitlab.merge_request",
                "notebook.book",
                "other.note",
                "unknown",
                "a..b",
                "",
                "a".repeat(ItemKind.MAX_LENGTH + 1)))
            assertThat(validator.isValid(name, context)).as(name).isFalse();
    }

    private static ItemDescriptor descriptor(String name, boolean reviewable) {
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.kind()).thenReturn(new ItemKind(name));
        when(descriptor.reviewable()).thenReturn(reviewable);
        return descriptor;
    }
}
