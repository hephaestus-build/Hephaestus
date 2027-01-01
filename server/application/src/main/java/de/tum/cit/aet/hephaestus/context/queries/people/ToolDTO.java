package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.queries.workspace.WorkTypeDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A tool of the workspace in its own words for places, roles and activities")
public record ToolDTO(
        @NonNull IntegrationKind key,
        @NonNull String name,

        @Nullable
        @Schema(
                description =
                        "Whether your access covers a connection of this tool, or you see a place of it. You may still"
                                + " see no work there. False if the tool only takes work that members submit; absent for an"
                                + " instance admin who is not a member")
        Boolean connected,

        @Nullable
        @Schema(
                description = "When the last update of this tool reached its end. If you can read several connections"
                        + " of it, this is the oldest of their last updates. Absent before the first update, and for"
                        + " a tool without a connection that you can read")
        Instant updatedAt,

        @Nullable
        @Schema(
                description = "Whether an update of this tool runs or waits to run; absent for an instance admin who is"
                        + " not a member")
        Boolean importing,

        @Nullable
        @Schema(
                description = "Whether this tool missed an update by its own schedule; absent for an instance admin who"
                        + " is not a member")
        Boolean late,

        @NonNull List<PlaceKindDTO> placeKinds,

        @NonNull List<WorkTypeDTO> types,

        @NonNull List<ActivityWordDTO> activities) {

    public record WordsDTO(@NonNull String one, @NonNull String many) {
        static WordsDTO from(ItemDescriptor.Words words) {
            return new WordsDTO(words.one(), words.many());
        }
    }

    public record PlaceKindDTO(
            @NonNull String code,
            @NonNull WordsDTO name,

            @NonNull @Schema(description = "The kinds that can directly contain this one; empty at the top")
            List<String> within,

            @NonNull @Schema(description = "The tool's roles in such a place, highest first")
            List<PlaceRoleDTO> roles) {
        static PlaceKindDTO from(PlaceKind kind) {
            return new PlaceKindDTO(
                    kind.code(),
                    WordsDTO.from(kind.name()),
                    kind.within().stream().sorted().toList(),
                    kind.roles().stream()
                            .map(role -> new PlaceRoleDTO(role.code(), role.name()))
                            .toList());
        }
    }

    public record PlaceRoleDTO(
            @NonNull String code, @NonNull String name) {}

    public record ActivityWordDTO(
            @NonNull
            @Schema(description = "Occurs again for a second kind of work, with the same verb and another count")
            String code,

            @NonNull @Schema(description = "Kinds of work that it happens on")
            List<String> itemKinds,

            @NonNull @Schema(description = "Activities with the same measure are counted together, and each item once")
            String measure,

            @NonNull @Schema(description = "What the person who acted did")
            String did,

            @NonNull
            @Schema(description = "What a count is called. It names the items, such as pull requests with comments")
            WordsDTO counted) {
        static ActivityWordDTO from(ActivityWord word) {
            return new ActivityWordDTO(
                    word.code(),
                    word.on().stream().map(ItemKind::value).sorted().toList(),
                    word.measure(),
                    word.did(),
                    WordsDTO.from(word.counted()));
        }
    }
}
