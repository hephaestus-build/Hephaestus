package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkCountsDTO.WorkLatestDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkDurationsDTO;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.WorkItemRowDTO;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The work of one type at the address of its tool: the shared question and its access rule, with the filters that only
 * this tool has. A condition is a part of the one text that lists and counts the work. It names the item {@code i} and
 * its repository {@code root}, and reads its choices as a text array from the parameter with the name of the filter.
 *
 * @param type the type of the work, such as {@code github.pull_request}
 * @param shared the shared filters that name a place of this tool, such as {@code repository}
 * @param places the condition of each further filter that names a place; it reads only {@code root}
 * @param facts the condition of each filter that names a fact of the work
 */
public record ToolWork(ItemKind type, Set<String> shared, Map<String, String> places, Map<String, String> facts) {

    /** @param sort {@code -lastEventAt}, the default, or {@code openedAt} */
    public record Paging(@Nullable String sort, @Nullable String cursor, int size) {}

    /**
     * @param sourceId the item in the tables of its tool
     * @param files whether the reader may read the files too: branches and checks belong to them
     */
    public record Row(WorkItemRowDTO work, long sourceId, boolean files) {}

    public record Page(List<Row> rows, @Nullable String next) {}

    public record Summary(
            @Nullable WorkCountDTO total, Map<String, WorkPlaceCountsDTO> places, List<WorkDurationsDTO> durations) {}

    public record WorkPlaceCountsDTO(
            @NonNull WorkCountDTO total,
            @Nullable WorkCountDTO open,
            @NonNull List<WorkWeekDTO> weeks,
            @NonNull List<WorkLatestDTO> latest) {}

    public record WorkWeekDTO(
            @NonNull LocalDate from, @NonNull WorkCountDTO opened) {}

    boolean takes(String key) {
        return shared.contains(key) || own(key);
    }

    boolean own(String key) {
        return places.containsKey(key) || facts.containsKey(key);
    }
}
