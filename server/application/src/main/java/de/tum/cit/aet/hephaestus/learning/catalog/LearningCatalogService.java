package de.tum.cit.aet.hephaestus.learning.catalog;

import de.tum.cit.aet.hephaestus.learning.catalog.LearningCatalog.Entry;
import de.tum.cit.aet.hephaestus.learning.catalog.LearningCatalog.State;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.LearningTextRules;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** How the instance admins change the catalog. A workspace keeps its own copy until its admin takes the new text. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class LearningCatalogService {
    private final LearningCatalog catalog;
    private final CatalogLock lock;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AuditLog audit;

    /** @param tag of the entry that the admin edited, or null to add one */
    public Entry save(String key, LearningKind kind, @Nullable String tag, CatalogContentDTO content) {
        lock.acquire();
        var before = catalog.entry(key).orElse(null);
        // A client that lost the answer sends the same save again.
        if (before != null
                && before.kind() == kind
                && before.state() != State.RELEASED
                && before.content().equals(content)) return before;
        if (tag == null) {
            if (before != null)
                throw ProblemType.LEARNING_KEY_IN_USE.conflict(
                        "The catalog already has an entry with the key " + key + ". Choose another key.", null);
        } else requireSame(before, key, tag);
        if (before != null && before.kind() != kind)
            throw new InvalidInputException("An entry keeps its kind. Add a new entry instead.");
        check(kind, content);
        var released = before == null ? null : before.released();
        if (content.equals(released)) return restore(Objects.requireNonNull(before));
        // An entry that a release dropped can leave a row with its kind, its place and its exclusion.
        if (before == null)
            jdbc.sql("DELETE FROM public.learning_catalog_entry WHERE key=:key")
                    .param("key", key)
                    .update();
        jdbc.sql("""
                INSERT INTO public.learning_catalog_entry(key,kind,content,base,position)
                SELECT :key,:kind,CAST(:content AS jsonb),CAST(:base AS jsonb),CAST(:position AS integer)
                ON CONFLICT (key) DO UPDATE SET content=excluded.content,
                    base=coalesce(learning_catalog_entry.base,excluded.base),updated_at=now()
                """)
                .param("key", key)
                .param("kind", kind.name())
                .param("content", json.writeValueAsString(content))
                .param("base", released == null ? null : json.writeValueAsString(released))
                .param(
                        "position",
                        before != null || kind != LearningKind.COMPETENCY
                                ? null
                                : catalog.entries().stream()
                                                .mapToInt(Entry::position)
                                                .max()
                                                .orElse(0)
                                        + 1)
                .update();
        return record(key, before);
    }

    private void check(LearningKind kind, CatalogContentDTO content) {
        LearningTextRules.checkPublished(kind, content.text());
        if (kind != LearningKind.COMPETENCY) {
            if (content.icon() != null
                    || content.color() != null
                    || !content.material().isEmpty())
                throw new InvalidInputException("Only a competency has an icon, a color and material.");
            return;
        }
        if (new HashSet<>(content.material()).size() != content.material().size())
            throw new InvalidInputException("Name each material once.");
        var material = new HashSet<String>();
        for (var entry : catalog.entries()) if (entry.kind() != LearningKind.COMPETENCY) material.add(entry.key());
        for (var explains : content.material())
            if (!material.contains(explains))
                throw new InvalidInputException("The catalog has no material with the key " + explains + ".");
    }

    /** Keeps the own text although the release brings another one. */
    public Entry keepOwn(String key, String tag) {
        lock.acquire();
        var before = requireSame(catalog.entry(key).orElse(null), key, tag);
        var released = before.released();
        if (before.state() != State.RELEASE_WAITING || released == null)
            throw new InvalidInputException("There is no newer text to decline.");
        jdbc.sql("UPDATE public.learning_catalog_entry SET base=CAST(:base AS jsonb),updated_at=now() WHERE key=:key")
                .param("key", key)
                .param("base", json.writeValueAsString(released))
                .update();
        return record(key, before);
    }

    /** Takes the released text, or deletes an entry that the release does not have. */
    public void reset(String key, String tag) {
        lock.acquire();
        var before = requireSame(catalog.entry(key).orElse(null), key, tag);
        if (before.released() != null) {
            restore(before);
            return;
        }
        for (var entry : catalog.entries())
            if (entry.content().material().contains(key))
                throw new InvalidInputException(
                        "“" + entry.content().text().name() + "” still names this entry. Remove it there first.");
        jdbc.sql("DELETE FROM public.learning_catalog_entry WHERE key=:key")
                .param("key", key)
                .update();
        audit.record(
                ConfigAuditEntry.instanceDeleted(ConfigAuditEntityType.LEARNING_CATALOG_ENTRY, key, snapshot(before)));
    }

    private Entry restore(Entry before) {
        jdbc.sql("UPDATE public.learning_catalog_entry SET content=NULL,base=NULL,updated_at=now() WHERE key=:key")
                .param("key", before.key())
                .update();
        return record(before.key(), before);
    }

    /** Workspaces can take the entry, or not. Those that have it keep it. */
    public Entry setOffered(String key, String tag, boolean offered) {
        lock.acquire();
        var before = catalog.entry(key).orElse(null);
        if (before != null && before.offered() == offered) return before;
        before = requireSame(before, key, tag);
        jdbc.sql("""
                INSERT INTO public.learning_catalog_entry(key,kind,excluded_at)
                VALUES (:key,:kind,CASE WHEN :offered THEN NULL ELSE now() END)
                ON CONFLICT (key) DO UPDATE SET excluded_at=excluded.excluded_at,updated_at=now()
                """)
                .param("key", key)
                .param("kind", before.kind().name())
                .param("offered", offered)
                .update();
        return record(key, before);
    }

    /** Puts the competencies in a new order. */
    public void setOrder(List<String> from, List<String> to) {
        lock.acquire();
        var now = catalog.entries().stream()
                .filter(entry -> entry.kind() == LearningKind.COMPETENCY)
                .map(Entry::key)
                .toList();
        if (now.equals(to)) return;
        if (!now.equals(from)) throw changed();
        if (to.size() != now.size() || !new HashSet<>(to).equals(new HashSet<>(now)))
            throw new InvalidInputException("Name every competency once in the new order.");
        for (int place = 0; place < to.size(); place++)
            jdbc.sql("""
                    INSERT INTO public.learning_catalog_entry(key,kind,position) VALUES (:key,'COMPETENCY',:place)
                    ON CONFLICT (key) DO UPDATE SET position=excluded.position,updated_at=now()
                    """).param("key", to.get(place)).param("place", place).update();
    }

    private static Entry requireSame(@Nullable Entry entry, String key, String tag) {
        if (entry == null) throw new EntityNotFoundException("Catalog entry", key);
        if (!entry.tag().equals(tag)) throw changed();
        return entry;
    }

    private static RuntimeException changed() {
        return ProblemType.CHANGED_SINCE_SHOWN.conflict("Somebody changed the catalog after you opened it.", null);
    }

    private Entry record(String key, @Nullable Entry before) {
        var after = catalog.entry(key).orElseThrow();
        audit.record(
                before == null
                        ? ConfigAuditEntry.instanceCreated(
                                ConfigAuditEntityType.LEARNING_CATALOG_ENTRY, key, snapshot(after))
                        : ConfigAuditEntry.instanceUpdated(
                                ConfigAuditEntityType.LEARNING_CATALOG_ENTRY, key, snapshot(before), snapshot(after)));
        return after;
    }

    private LearningCatalogSnapshot snapshot(Entry entry) {
        return new LearningCatalogSnapshot(
                entry.key(),
                entry.kind(),
                entry.content().text().name(),
                CanonicalDigest.sha256Hex(json.writeValueAsString(entry.content())),
                entry.base() == null ? null : CanonicalDigest.sha256Hex(json.writeValueAsString(entry.base())),
                entry.offered());
    }
}
