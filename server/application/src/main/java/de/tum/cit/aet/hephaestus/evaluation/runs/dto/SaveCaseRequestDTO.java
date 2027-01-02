package de.tum.cit.aet.hephaestus.evaluation.runs.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/** The practice determines which sources to capture. Saving a case starts no test. */
public record SaveCaseRequestDTO(
        @NotNull @Valid CaseSourceDTO trial,

        @Nullable @Size(max = 4000) @Pattern(regexp = "[^\\x00]*")
        String note) {
    public record CaseSourceDTO(
            @NotNull @Pattern(regexp = "^[a-z0-9][a-z0-9-]{0,63}$")
            String practiceSlug,

            @Nullable @Pattern(regexp = "^[1-9][0-9]{0,17}$")
            String itemId,

            @Nullable @Pattern(regexp = "^[1-9][0-9]{0,17}$")
            String practiceVersionId,

            @Nullable @Size(max = 2048) String itemUrl) {
        public TestItemDTO item() {
            return new TestItemDTO(practiceSlug, itemId, itemUrl);
        }

        @Schema(hidden = true)
        @AssertTrue(message = "Name the item by its id or by its address, not both.")
        public boolean isOneItem() {
            return item().isOneItem();
        }
    }
}
