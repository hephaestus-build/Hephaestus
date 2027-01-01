package de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO.WorkCountBeforeDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO.PersonRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "WorkCounts", description = "The work that a query selects, counted as a whole and by the asked keys")
public record WorkCountsDTO(
        @NonNull @Schema(description = "When the stored work was read")
        Instant asOf,

        @Nullable @Schema(description = "First UTC day of the period; absent if the query has none")
        LocalDate from,

        @Nullable @Schema(description = "The UTC day after the last day of the period")
        LocalDate to,

        @Nullable
        @Schema(
                description =
                        "Absent if the query names not exactly one type, if this work can be nowhere that you can read, or if its tool did not answer in full. That is not zero")
        WorkCountDTO total,

        @NonNull @Schema(description = "One entry for each value of the keys in `by`; empty without `by`")
        List<WorkCountGroupDTO> groups,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "True if there are more groups than the 500 given: a missing group is then not zero")
        boolean moreGroups,

        @Nullable
        @Schema(
                description =
                        "How many groups are left out, automated accounts included. Absent if none is, or if only `moreGroups` is known")
        Integer groupsLeftOut,

        @NonNull @Schema(description = "The tools that did not answer in full, so work of them can be missing here")
        List<IncompleteToolDTO> incomplete) {

    @Schema(name = "IncompleteTool")
    public record IncompleteToolDTO(
            @NonNull IntegrationKind tool,

            @Nullable
            @Schema(
                    description =
                            "The server of the connection. Absent if you read the tool on one server only: then its own name is enough")
            String name) {

        /**
         * @param missing the connections that did not answer in full
         * @param visible all connections that the reader sees. One that they do not see is not named, and a server is
         *     told apart only from the servers that they know
         */
        public static List<IncompleteToolDTO> of(Collection<Origin> missing, Collection<Origin> visible) {
            var servers = visible.stream()
                    .filter(origin -> origin.host() != null)
                    .collect(Collectors.groupingBy(
                            Origin::provider, Collectors.mapping(Origin::host, Collectors.toSet())));
            return missing.stream()
                    .filter(visible::contains)
                    .map(origin -> new IncompleteToolDTO(
                            IntegrationKind.fromName(origin.provider()),
                            servers.getOrDefault(origin.provider(), Set.of()).size() > 1 ? origin.host() : null))
                    .distinct()
                    .sorted(Comparator.comparing(IncompleteToolDTO::tool)
                            .thenComparing(IncompleteToolDTO::name, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .toList();
        }
    }

    @Schema(name = "WorkCountGroup")
    public record WorkCountGroupDTO(
            @NonNull
            @Schema(description = "The value of each key in `by`. A key is absent where the item has no value for it")
            Map<String, String> by,

            @NonNull @Schema(description = "Pass unchanged to the list of work items to get the items of this group")
            String query,

            @Nullable
            @Schema(
                    description =
                            "Absent if the group can hold more than one type, as types are never added up, or if its tool did not answer in full")
            Integer count,

            @Nullable
            @Schema(
                    description =
                            "The same group in the period of equal length before. For activity it is absent if the history of that period is not known, which is not zero")
            WorkCountBeforeDTO before,

            @Nullable
            @Schema(
                    description =
                            "The latest activity of the group, in the period before if the asked one has none. For stored work: the latest recorded change. The groups of activity are in this order, latest first. The groups of people begin with the reader and are never in the order of their number")
            Instant at,

            @Nullable
            @Schema(
                    description =
                            "For activity: the items of each week of the period, from Monday, the first week first. The first and the last week can be shorter. An item that was active in two weeks is in both, so the sum can be more than `count`. Absent where `count` is absent and in groups by day or week")
            List<Integer> weeks,

            @Nullable
            @Schema(
                    description =
                            "For activity: the items of each UTC day of the period, the first day first. Absent where `weeks` is absent")
            List<Integer> days,

            @Nullable
            @Schema(description = "When the oldest item of the group was opened; absent for activity and for a person")
            Instant oldest,

            @NonNull @Schema(description = "At most three items, latest first")
            List<WorkLatestDTO> latest,

            @Nullable @Schema(description = "True if the person of the group is an automated account; otherwise absent")
            Boolean automated,

            @Nullable @Schema(description = "True if you are the person of the group; otherwise absent")
            Boolean viewer,

            @Nullable
            @Schema(
                    description =
                            "The person of the group, with one of their accounts; absent without `person` in `by`")
            PersonRefDTO person) {}

    @Schema(name = "WorkLatest")
    public record WorkLatestDTO(
            @NonNull String id,

            @NonNull @Schema(description = "The type of the work, such as `github.pull_request`")
            String type,

            ProviderReference.@NonNull Visible reference,
            @NonNull Instant at,

            @Nullable @Schema(description = "The tool's activity code, for activity")
            String event) {}
}
