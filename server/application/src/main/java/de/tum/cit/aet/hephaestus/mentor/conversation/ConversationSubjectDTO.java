package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What a question is about. It holds addresses only, never the words of the work.")
public record ConversationSubjectDTO(
        @NotNull @Pattern(regexp = "^[1-9][0-9]{0,18}$") @NonNull
        String itemId,

        @Size(max = 512)
        @Pattern(regexp = "^[a-z]{1,20}:[\\s\\S]+$")
        @Storable
        @Schema(
                description =
                        "The part of the item, as the page addresses it, for example"
                                + " \"file:src/app.ts:NEW:42\", \"comment:<id>\" or \"result:<id>\". Absent for the whole item.")
        @Nullable
        String part,

        @Size(min = 1, max = 512)
        @Storable
        @Schema(description = "The revision of the item that the page showed, if the page knows one")
        @Nullable
        String revision) {}
