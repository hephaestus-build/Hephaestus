package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A place of a connected tool that you can see")
public record WorkPlaceDTO(
        @NonNull @Schema(description = "Stable for one place, however many connections reach it")
        String key,

        @Nullable @Schema(description = "The place that contains this one, if you can see it")
        String parentKey,

        @NonNull IntegrationKind tool,

        @Nullable @Schema(description = "A code of the tool's place kinds; absent if the connection is the place")
        String kind,

        ProviderReference.@NonNull Visible reference,
        @NonNull List<ProviderReference.Origin> connections,

        @Nullable @Schema(description = "How far work was read; absent if this kind of place holds none")
        CoverageDTO coverage,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Whether you can see who is in this place")
        boolean membersVisible) {
    static WorkPlaceDTO from(PlaceReader.Place place) {
        var coverage = place.coverage();
        return new WorkPlaceDTO(
                place.key(),
                place.parentKey(),
                tool(place),
                place.kind(),
                place.reference(),
                place.connections(),
                coverage == null
                        ? null
                        : new CoverageDTO(
                                coverage.since(), coverage.lastReadAt(), coverage.complete(), coverage.gapFrom()),
                place.peopleReadable());
    }

    static IntegrationKind tool(PlaceReader.Place place) {
        return IntegrationKind.fromName(place.reference().origin().provider());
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
