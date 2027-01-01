package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.OfferedTexts;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** What the instance offers to its workspaces: the entries of this release with the changes of the instance admins. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LearningCatalog implements OfferedTexts {
    private final JdbcClient jdbc;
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
     * @param tag changes with everything that an admin sees of the entry
     */
    public record Entry(
            String key,
            LearningKind kind,
            CatalogContentDTO content,
            @Nullable CatalogContentDTO released,
            @Nullable CatalogContentDTO base,
            int position,
            boolean offered,
            State state,
            String tag) {}

    private record Row(
            LearningKind kind,
            @Nullable CatalogContentDTO content,
            @Nullable CatalogContentDTO base,
            @Nullable Integer position,
            boolean offered) {}

    /** The competencies in their order, then the material by its name. */
    public List<Entry> entries() {
        var rows = new HashMap<String, Row>();
        jdbc.sql(
                        "SELECT key,kind,content,base,position,excluded_at IS NULL AS offered FROM public.learning_catalog_entry")
                .query((row, _) -> rows.put(
                        row.getString("key"),
                        new Row(
                                LearningKind.valueOf(row.getString("kind")),
                                content(row.getString("content")),
                                content(row.getString("base")),
                                row.getObject("position", Integer.class),
                                row.getBoolean("offered"))))
                .list();
        var places = new HashMap<String, Integer>();
        for (var key : bundled.entries().keySet()) places.put(key, places.size());

        var keys = new TreeSet<>(bundled.entries().keySet());
        keys.addAll(rows.keySet());
        var entries = new ArrayList<Entry>();
        for (var key : keys) {
            var row = rows.get(key);
            var changed = row == null ? null : row.content();
            var shipped = bundled.entries().get(key);
            // An entry that was written here keeps its key, also if a release brings another kind of entry with it.
            if (shipped != null && row != null && changed != null && row.kind() != shipped.kind()) shipped = null;
            var released = shipped == null ? null : shipped.content();
            var base = row == null ? null : row.base();
            var content = changed == null ? released : changed;
            // The release dropped an entry that nobody changed here.
            if (content == null) continue;
            int position = row != null && row.position() != null ? row.position() : places.getOrDefault(key, 0);
            boolean offered = row == null || row.offered();
            entries.add(new Entry(
                    key,
                    shipped == null ? Objects.requireNonNull(row).kind() : shipped.kind(),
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
        entries.sort(Comparator.comparing((Entry entry) -> entry.kind() != LearningKind.COMPETENCY)
                .thenComparingInt(entry -> entry.kind() == LearningKind.COMPETENCY ? entry.position() : 0)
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
                        entry -> new Ref(entry.kind(), entry.key()),
                        entry -> entry.content().text()));
    }

    private @Nullable CatalogContentDTO content(@Nullable String stored) {
        return stored == null ? null : json.readValue(stored, CatalogContentDTO.class);
    }
}
