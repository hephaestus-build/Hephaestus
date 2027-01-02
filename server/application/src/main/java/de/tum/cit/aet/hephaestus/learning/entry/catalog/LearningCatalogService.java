package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningLinkService;
import de.tum.cit.aet.hephaestus.learning.entry.LearningTextRules;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog.Entry;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.LearningCatalog.State;
import de.tum.cit.aet.hephaestus.learning.entry.catalog.dto.CatalogContentDTO;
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
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final LearningCatalogRepository stored;
    private final JsonMapper json;
    private final AuditLog audit;

    /** @param tag of the entry that the admin edited, or null to add one */
    public Entry save(String key, LearningType type, @Nullable String tag, CatalogContentDTO content) {
        stored.lock();
        var before = catalog.entry(key).orElse(null);
        // A client that lost the answer sends the same save again.
        if (before != null
                && before.type() == type
                && before.state() != State.RELEASED
                && before.content().equals(content)) return before;
        if (tag == null) {
            if (before != null)
                throw ProblemType.LEARNING_KEY_IN_USE.conflict(
                        "The catalog already has an entry with the key " + key + ". Choose another key.", null);
        } else requireSame(before, key, tag);
        if (before != null && before.type() != type)
            throw new InvalidInputException("An entry keeps its type. Add a new entry instead.");
        check(key, type, content);
        var released = before == null ? null : before.released();
        if (content.equals(released)) return restore(Objects.requireNonNull(before));
        // An entry that a release dropped can leave a row with its type, its place and its exclusion.
        if (before == null) stored.delete(key);
        @Nullable
        Integer position = before != null || type != LearningType.COMPETENCY
                ? null
                : catalog.entries().stream().mapToInt(Entry::position).max().orElse(0) + 1;
        stored.save(key, type, content, released, position);
        return record(key, before);
    }

    private void check(String key, LearningType type, CatalogContentDTO content) {
        LearningTextRules.checkPublished(type, content.text());
        if (content.text().source() == LearningSource.ITEM)
            throw new InvalidInputException("The instance has no work of its own. Write a page or name a web address.");
        if (type != LearningType.COMPETENCY && (content.icon() != null || content.color() != null))
            throw new InvalidInputException("Only a competency has an icon and a color.");
        if (new HashSet<>(content.helpedBy()).size() != content.helpedBy().size())
            throw new InvalidInputException("Name each entry once.");
        var types = catalog.entries().stream().collect(Collectors.toMap(Entry::key, Entry::type));
        for (var helper : content.helpedBy()) {
            var from = types.get(helper);
            if (from == null) throw new InvalidInputException("The catalog has no entry with the key " + helper + ".");
            if (!from.canHelpWith(type)) throw LearningLinkService.refused(helper, key);
        }
    }

    /** Keeps the own text although the release brings another one. */
    public Entry keepOwn(String key, String tag) {
        stored.lock();
        var before = requireSame(catalog.entry(key).orElse(null), key, tag);
        var released = before.released();
        if (before.state() != State.RELEASE_WAITING || released == null)
            throw new InvalidInputException("There is no newer text to decline.");
        stored.setBase(key, released);
        return record(key, before);
    }

    /** Takes the released text, or deletes an entry that the release does not have. */
    public void reset(String key, String tag) {
        stored.lock();
        var before = requireSame(catalog.entry(key).orElse(null), key, tag);
        if (before.released() != null) {
            restore(before);
            return;
        }
        for (var entry : catalog.entries())
            if (entry.content().helpedBy().contains(key))
                throw new InvalidInputException(
                        "“" + entry.content().text().name() + "” still names this entry. Remove it there first.");
        stored.delete(key);
        audit.record(
                ConfigAuditEntry.instanceDeleted(ConfigAuditEntityType.LEARNING_CATALOG_ENTRY, key, snapshot(before)));
    }

    private Entry restore(Entry before) {
        stored.restore(before.key());
        return record(before.key(), before);
    }

    /** Workspaces can take the entry, or not. Those that have it keep it. */
    public Entry setOffered(String key, String tag, boolean offered) {
        stored.lock();
        var before = catalog.entry(key).orElse(null);
        if (before != null && before.offered() == offered) return before;
        before = requireSame(before, key, tag);
        stored.setOffered(key, before.type(), offered);
        return record(key, before);
    }

    /** Puts the competencies in a new order. */
    public void setOrder(List<String> from, List<String> to) {
        stored.lock();
        var now = catalog.entries().stream()
                .filter(entry -> entry.type() == LearningType.COMPETENCY)
                .map(Entry::key)
                .toList();
        if (now.equals(to)) return;
        if (!now.equals(from)) throw changed();
        if (to.size() != now.size() || !new HashSet<>(to).equals(new HashSet<>(now)))
            throw new InvalidInputException("Name every competency once in the new order.");
        stored.setOrder(to);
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
                entry.type(),
                entry.content().text().name(),
                CanonicalDigest.sha256Hex(json.writeValueAsString(entry.content())),
                entry.base() == null ? null : CanonicalDigest.sha256Hex(json.writeValueAsString(entry.base())),
                entry.offered());
    }
}
