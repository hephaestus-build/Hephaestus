package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(
        description =
                "What each tool of the workspace calls its places and activities, and the places that you can see")
public record PlacesDTO(
        @NonNull List<PlaceToolDTO> tools, @NonNull List<WorkPlaceDTO> places) {

    public record PlaceToolDTO(
            @NonNull IntegrationKind provider,
            @NonNull List<PlaceKindDTO> placeKinds,
            @NonNull List<ActivityWordDTO> activities) {}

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
            @NonNull String code,

            @NonNull @Schema(description = "Kinds of work that it happens on")
            List<String> itemKinds,

            @NonNull @Schema(description = "Activities with the same measure are counted together, and each item once")
            String measure,

            @NonNull @Schema(description = "What the person who acted did")
            String did,

            @NonNull @Schema(description = "What a count is called for the person that it is credited to")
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

    public record WorkPlaceDTO(
            @NonNull @Schema(description = "Stable for one place, however many connections reach it")
            String key,

            @Nullable @Schema(description = "The place that contains this one, if you can see it")
            String parentKey,

            @Nullable @Schema(description = "A code of the tool's place kinds; absent if the connection is the place")
            String kind,

            ProviderReference.@NonNull Visible reference,
            @NonNull List<ProviderReference.Origin> connections,

            @Nullable @Schema(description = "How far work was read; absent if this kind of place holds none")
            CoverageDTO coverage,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether you can see who is in this place")
            boolean peopleVisible) {
        static WorkPlaceDTO from(PlaceReader.Place place) {
            var coverage = place.coverage();
            return new WorkPlaceDTO(
                    place.key(),
                    place.parentKey(),
                    place.kind(),
                    place.reference(),
                    place.connections(),
                    coverage == null
                            ? null
                            : new CoverageDTO(
                                    coverage.since(), coverage.lastReadAt(), coverage.complete(), coverage.gapFrom()),
                    place.peopleReadable());
        }
    }

    public record CoverageDTO(
            @Nullable @Schema(description = "Start of what was read; absent if it is not known")
            Instant since,

            @Nullable Instant lastReadAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether everything the tool has here was read once")
            boolean complete,

            @Nullable @Schema(description = "Work up to this time can be missing")
            Instant gapFrom) {}
}
