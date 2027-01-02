package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.OfferedTexts;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** What the instance offers to its workspaces: the entries of this release with the changes of the instance admins. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LearningCatalog implements OfferedTexts {
    private final LearningCatalogRepository stored;
    private final JsonMapper json;
    private final BundledLearning bundled;

    public enum State {
        /** As this release brings it. */
        RELEASED,
        /** Changed here. The release has nothing newer. */
        CHANGED_HERE,
        /** Changed here, and the release now brings another text. */
        RELEASE_WAITING,
        /** Written here. */
        OWN,
        /** Changed here, and no longer part of the release. */
        NO_LONGER_RELEASED
    }

    /**
     * @param released what this release brings, or null if it has no such entry
     * @param base the released text that an admin last saw when they kept their own, or null if nothing was changed here
     * @param tag changes with the texts, the look, the helpers and the offer, but not with the place among the competencies
     */
    public record Entry(
            String key,
            LearningType type,
            CatalogContentDTO content,
            @Nullable CatalogContentDTO released,
            @Nullable CatalogContentDTO base,
            int position,
            boolean offered,
            State state,
            String tag) {}

    /** The competencies in their order, then the learning outcomes, activities and resources by their name. */
    public List<Entry> entries() {
        var rows = stored.all();
        var places = new HashMap<String, Integer>();
        for (var key : bundled.entries().keySet()) places.put(key, places.size());

        var keys = new TreeSet<>(bundled.entries().keySet());
        keys.addAll(rows.keySet());
        var entries = new ArrayList<Entry>();
        for (var key : keys) {
            var row = rows.get(key);
            var changed = row == null ? null : row.content();
            var shipped = bundled.entries().get(key);
            // An entry that was written here keeps its key, also if a release brings another type of entry with it.
            if (shipped != null && row != null && changed != null && row.type() != shipped.type()) shipped = null;
            var released = shipped == null ? null : shipped.content();
            var base = row == null ? null : row.base();
            var content = changed == null ? released : changed;
            // The release dropped an entry that nobody changed here.
            if (content == null) continue;
            int position = row != null && row.position() != null ? row.position() : places.getOrDefault(key, 0);
            boolean offered = row == null || row.offered();
            entries.add(new Entry(
                    key,
                    shipped == null ? Objects.requireNonNull(row).type() : shipped.type(),
                    content,
                    released,
                    base,
                    position,
                    offered,
                    state(changed, released, base),
                    new CanonicalDigest()
                            .add(json.writeValueAsString(content))
                            .addNullable(released == null ? null : json.writeValueAsString(released))
                            .addNullable(base == null ? null : json.writeValueAsString(base))
                            .addInt(offered ? 1 : 0)
                            .hex()));
        }
        entries.sort(Comparator.comparing((Entry entry) -> entry.type().kind())
                .thenComparing(entry -> entry.type() != LearningType.COMPETENCY)
                .thenComparingInt(entry -> entry.type() == LearningType.COMPETENCY ? entry.position() : 0)
                .thenComparing(entry -> entry.content().text().name(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Entry::key));
        return entries;
    }

    private static State state(
            @Nullable CatalogContentDTO changed,
            @Nullable CatalogContentDTO released,
            @Nullable CatalogContentDTO base) {
        if (changed == null) return State.RELEASED;
        if (released == null) return base == null ? State.OWN : State.NO_LONGER_RELEASED;
        return released.equals(base) ? State.CHANGED_HERE : State.RELEASE_WAITING;
    }

    public Optional<Entry> entry(String key) {
        return entries().stream().filter(entry -> entry.key().equals(key)).findFirst();
    }

    /** What a workspace can take, in order. */
    public Map<String, Entry> offered() {
        return entries().stream()
                .filter(Entry::offered)
                .collect(Collectors.toMap(Entry::key, entry -> entry, (first, _) -> first, LinkedHashMap::new));
    }

    @Override
    public Map<Ref, LearningContentDTO> words() {
        return offered().values().stream()
                .collect(Collectors.toMap(
                        entry -> new Ref(entry.type(), entry.key()),
                        entry -> entry.content().text()));
    }
}
