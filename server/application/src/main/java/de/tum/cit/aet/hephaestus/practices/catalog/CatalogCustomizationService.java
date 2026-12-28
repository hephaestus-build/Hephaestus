package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogGroupInputDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogGroupUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogOfferPreviewDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeInputDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseFieldDTO;
import de.tum.cit.aet.hephaestus.practices.practice.GroupDefinition;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionMerge;
import de.tum.cit.aet.hephaestus.practices.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.SourceContractPins;
import de.tum.cit.aet.hephaestus.practices.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowComparison;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@ConditionalOnServerRole
public class CatalogCustomizationService {
    private final CatalogService catalogService;
    private final CatalogEntryRepository entries;
    private final PracticeRepository practices;
    private final SourceContractPins pins;
    private final PracticeFiles files;
    private final StoredWorkflows workflows;
    private final CatalogLock lock;
    private final JsonMapper mapper;
    private final AuditLog audit;

    @Transactional
    public CatalogOffer<CatalogPracticeDocument> createPractice(CatalogPracticeInputDTO input) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        if (catalog.practice(input.slug()).isPresent())
            throw new CatalogConflictException("This catalog slug already exists.");
        return writePractice(
                catalog,
                input.slug(),
                checked(catalog, input.slug(), input.content()),
                input.content().position());
    }

    public CatalogOfferPreviewDTO preview(String slug, CatalogPracticeUpdateDTO input) {
        var catalog = catalogService.effectiveCatalog();
        var current = practice(catalog, slug);
        var proposed = checked(catalog, slug, input);
        var shipped = current.shipped();
        var fields = pins.changes(
                shipped == null ? null : shipped.definition(),
                current.effective().definition(),
                proposed.definition());
        return new CatalogOfferPreviewDTO(
                slug,
                shipped == null ? null : shipped.definition(),
                current.effective().definition(),
                proposed.definition(),
                fields.stream().map(PracticeReleaseFieldDTO::of).toList(),
                workflows.describe(proposed.workflow()),
                WorkflowComparison.catalog(current.effective().workflow(), proposed.workflow()),
                current.offered() ? practices.countWorkspacesByCatalogSlug(slug) : 0,
                previewTag(current, proposed, input.position()));
    }

    private String previewTag(
            CatalogOffer<CatalogPracticeDocument> current,
            CatalogPracticeDocument proposed,
            @Nullable Integer position) {
        return new CanonicalDigest()
                .add(current.etag())
                .add(mapper.writeValueAsString(proposed))
                .addNullable(position == null ? null : position.toString())
                .hex();
    }

    @Transactional
    public CatalogOffer<CatalogPracticeDocument> updatePractice(
            String slug, CatalogPracticeUpdateDTO input, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        var current = practice(catalog, slug);
        var proposed = checked(catalog, slug, input);
        // Existing text edits can use the entry ETag. Replacing a package requires the exact preview.
        if (input.workflow() != null
                || input.useStandard()
                || precondition == null
                || !precondition.matchesExact(current.etag()))
            EntityTagPrecondition.requireExact(precondition, previewTag(current, proposed, input.position()));
        return writePractice(catalog, slug, proposed, input.position());
    }

    private CatalogPracticeDocument checked(EffectiveCatalog catalog, String slug, CatalogPracticeUpdateDTO input) {
        var current = catalog.practice(slug);
        ItemKind kind = new ItemKind(input.kind());
        if (current.isPresent() && !current.get().effective().kind().equals(kind))
            throw new InvalidInputException("A catalog practice keeps its item kind.");
        if (input.workflow() != null && input.useStandard())
            throw new InvalidInputException("Choose a package or Standard.");
        var requested = input.definition().toDefinition();
        var definition = current.map(entry -> pins.forEdit(entry.effective().definition(), requested))
                .orElseGet(() -> pins.forNew(requested));
        var workflow = input.useStandard()
                ? null
                : input.workflow() == null
                        ? current.map(entry -> entry.effective().workflow()).orElse(null)
                        : workflows.checked(input.workflow());
        var document = new CatalogPracticeDocument(kind, input.groupSlug(), definition, workflow);
        if (workflow != null) workflows.requireFit(kind, definition, workflow);
        pins.validateKeepingPin(kind, definition);
        files.requireSavable(document, workflow == null ? Map.of() : workflow.files());
        if (document.groupSlug() != null) group(catalog, document.groupSlug());
        return document;
    }

    private CatalogOffer<CatalogPracticeDocument> writePractice(
            EffectiveCatalog catalog, String slug, CatalogPracticeDocument document, @Nullable Integer position) {
        var current = catalog.practice(slug);
        var entry = authoredEntry(catalog, CatalogEntryType.PRACTICE, slug, position, document.groupSlug());
        entry.setKind(document.kind());
        entry.setDefinition(mapper.valueToTree(document.content()));
        entries.saveAndFlush(entry);
        var result = practice(catalogService.effectiveCatalog(), slug);
        record(CatalogEntryType.PRACTICE, slug, current.map(this::snapshot).orElse(null), snapshot(result));
        return result;
    }

    @Transactional
    public CatalogOffer<GroupDefinition> createGroup(CatalogGroupInputDTO input) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        if (catalog.group(input.slug()).isPresent())
            throw new CatalogConflictException("This catalog slug already exists.");
        return writeGroup(
                catalog,
                input.slug(),
                new GroupDefinition(
                        input.content().name(),
                        input.content().description(),
                        input.content().icon(),
                        input.content().color()),
                input.content().position());
    }

    @Transactional
    public CatalogOffer<GroupDefinition> updateGroup(
            String slug, CatalogGroupUpdateDTO input, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        EntityTagPrecondition.requireExact(precondition, group(catalog, slug).etag());
        return writeGroup(
                catalog,
                slug,
                new GroupDefinition(input.name(), input.description(), input.icon(), input.color()),
                input.position());
    }

    private CatalogOffer<GroupDefinition> writeGroup(
            EffectiveCatalog catalog, String slug, GroupDefinition definition, @Nullable Integer position) {
        var current = catalog.group(slug);
        var entry = authoredEntry(catalog, CatalogEntryType.GROUP, slug, position, null);
        entry.setDefinition(mapper.valueToTree(definition));
        entries.saveAndFlush(entry);
        var result = group(catalogService.effectiveCatalog(), slug);
        record(CatalogEntryType.GROUP, slug, current.map(this::snapshot).orElse(null), snapshot(result));
        return result;
    }

    private CatalogEntry authoredEntry(
            EffectiveCatalog catalog,
            CatalogEntryType type,
            String slug,
            @Nullable Integer position,
            @Nullable String groupSlug) {
        CatalogEntry entry = row(type, slug);
        var current = type == CatalogEntryType.PRACTICE ? catalog.practice(slug) : catalog.group(slug);
        if (entry.getBase() == null) {
            Object shipped = current.isEmpty() ? null : current.get().shipped();
            entry.setBase(shipped == null ? null : mapper.valueToTree(shipped));
        }
        Optional<Integer> previousPosition = type == CatalogEntryType.PRACTICE
                ? catalog.practice(slug)
                        .filter(offer -> Objects.equals(offer.effective().groupSlug(), groupSlug))
                        .map(CatalogOffer::position)
                : catalog.group(slug).map(CatalogOffer::position);
        entry.setPosition(
                position == null ? previousPosition.orElseGet(() -> nextPosition(catalog, type, groupSlug)) : position);
        return entry;
    }

    @Transactional
    public void setExcluded(
            CatalogEntryType type, String slug, boolean excluded, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        var current = offer(catalog, type, slug);
        EntityTagPrecondition.requireExact(precondition, current.etag());
        CatalogSnapshot before = snapshot(current);
        CatalogEntry entry = row(type, slug);
        if (excluded != (entry.getExcludedAt() != null)) {
            entry.setExcludedAt(excluded ? Instant.now() : null);
            entries.saveAndFlush(entry);
            record(type, slug, before, snapshot(offer(catalogService.effectiveCatalog(), type, slug)));
        }
    }

    @Transactional
    public void reset(CatalogEntryType type, String slug, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        var current = offer(catalog, type, slug);
        EntityTagPrecondition.requireExact(precondition, current.etag());
        CatalogSnapshot before = snapshot(current);
        CatalogEntry entry = row(type, slug);
        if (current.shipped() == null) {
            throw new InvalidInputException("This entry has no shipped definition to restore.");
        }
        if (type == CatalogEntryType.PRACTICE) {
            var practice = practice(catalog, slug);
            var shipped = Objects.requireNonNull(practice.shipped());
            if (!practice.effective().kind().equals(shipped.kind()))
                throw new CatalogConflictException("A catalog reset cannot change the practice's item kind.");
        }
        entry.setKind(null);
        entry.setDefinition(null);
        entry.setBase(null);
        entries.saveAndFlush(entry);
        record(type, slug, before, snapshot(offer(catalogService.effectiveCatalog(), type, slug)));
    }

    @Transactional
    public void acknowledge(CatalogEntryType type, String slug, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        var current = offer(catalog, type, slug);
        EntityTagPrecondition.requireExact(precondition, current.etag());
        CatalogSnapshot before = snapshot(current);
        CatalogEntry entry = row(type, slug);
        Object shipped = current.shipped();
        if (shipped == null) throw new InvalidInputException("This entry has no shipped definition.");
        if (entry.getDefinition() != null) {
            entry.setBase(mapper.valueToTree(shipped));
            entries.saveAndFlush(entry);
            record(type, slug, before, snapshot(offer(catalogService.effectiveCatalog(), type, slug)));
        }
    }

    @Transactional
    public void reorderGroups(List<String> slugs, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        EntityTagPrecondition.requireExact(precondition, catalog.etag());
        var existing = catalog.groups().stream().map(CatalogOffer::slug).toList();
        var requested = Set.copyOf(slugs);
        if (slugs.size() != requested.size() || !requested.equals(Set.copyOf(existing))) {
            throw new InvalidInputException("List every catalog group once in the order.");
        }
        for (int position = 0; position < slugs.size(); position++) {
            CatalogEntry entry = row(CatalogEntryType.GROUP, slugs.get(position));
            entry.setPosition(position);
            entries.save(entry);
        }
        entries.flush();
    }

    @Transactional
    public void resetOrder(@Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        EntityTagPrecondition.requireExact(
                precondition, catalogService.effectiveCatalog().etag());
        entries.clearPositions(Instant.now());
    }

    private CatalogEntry row(CatalogEntryType type, String slug) {
        return entries.findById(new CatalogEntry.Id(type, slug)).orElseGet(() -> new CatalogEntry(type, slug));
    }

    private static CatalogOffer<?> offer(EffectiveCatalog catalog, CatalogEntryType type, String slug) {
        return type == CatalogEntryType.PRACTICE ? practice(catalog, slug) : group(catalog, slug);
    }

    private static CatalogOffer<CatalogPracticeDocument> practice(EffectiveCatalog catalog, String slug) {
        return catalog.practice(slug).orElseThrow(() -> new EntityNotFoundException("Catalog practice", slug));
    }

    private static CatalogOffer<GroupDefinition> group(EffectiveCatalog catalog, String slug) {
        return catalog.group(slug).orElseThrow(() -> new EntityNotFoundException("Catalog group", slug));
    }

    @Transactional
    public CatalogOffer<CatalogPracticeDocument> applyRelease(
            String slug,
            Map<PracticeDefinitionField, PracticeReleaseChoice> choices,
            PracticeReleaseChoice workflowChoice,
            @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        var current = practice(catalog, slug);
        EntityTagPrecondition.requireExact(precondition, current.etag());
        var shipped = current.shipped();
        if (shipped == null) throw new EntityNotFoundException("Catalog practice release", slug);
        var definition = PracticeDefinitionMerge.apply(
                pins.changes(
                        current.base() == null ? null : current.base().definition(),
                        current.effective().definition(),
                        shipped.definition()),
                current.effective().definition(),
                shipped.definition(),
                choices);
        definition = pins.forCatalog(current.effective().definition(), definition);
        if (workflowChoice == PracticeReleaseChoice.OFFERED) definition = definition.withoutScript();
        pins.validateKeepingPin(current.effective().kind(), definition);
        var selected = workflowChoice == PracticeReleaseChoice.OFFERED
                ? shipped.workflow()
                : current.effective().workflow();
        if (selected != null) workflows.requireFit(current.effective().kind(), definition, selected);
        var merged = new CatalogPracticeDocument(
                current.effective().kind(), current.effective().groupSlug(), definition, selected);
        if (!pins.same(merged, shipped)) files.requireSavable(merged, selected == null ? Map.of() : selected.files());
        var before = snapshot(current);
        var entry = row(CatalogEntryType.PRACTICE, slug);
        entry.setKind(current.effective().kind());
        entry.setDefinition(mapper.valueToTree(merged.content()));
        entry.setBase(mapper.valueToTree(shipped));
        entries.saveAndFlush(entry);
        var result = catalogService.practice(slug);
        record(CatalogEntryType.PRACTICE, slug, before, snapshot(result));
        return result;
    }

    @Transactional
    public void move(
            String slug, @Nullable String groupSlug, int position, @Nullable EntityTagPrecondition precondition) {
        lock.acquire();
        var catalog = catalogService.effectiveCatalog();
        EntityTagPrecondition.requireExact(precondition, catalog.etag());
        var current = practice(catalog, slug);
        var before = snapshot(current);
        if (groupSlug != null) group(catalog, groupSlug);
        CatalogEntry entry = row(CatalogEntryType.PRACTICE, slug);
        var document = current.effective();
        entry.setKind(document.kind());
        entry.setDefinition(mapper.valueToTree(
                new CatalogPracticeDocument(document.kind(), groupSlug, document.definition(), document.workflow())
                        .content()));
        if (entry.getBase() == null)
            entry.setBase(current.shipped() == null ? null : mapper.valueToTree(current.shipped()));
        entries.saveAndFlush(entry);
        var changed = catalogService.effectiveCatalog();
        var peers = new ArrayList<>(changed.practices().stream()
                .filter(offer -> !offer.slug().equals(slug)
                        && Objects.equals(offer.effective().groupSlug(), groupSlug))
                .toList());
        peers.add(Math.min(position, peers.size()), practice(changed, slug));
        resequence(peers);
        if (!Objects.equals(document.groupSlug(), groupSlug)) {
            resequence(changed.practices().stream()
                    .filter(offer -> Objects.equals(offer.effective().groupSlug(), document.groupSlug()))
                    .toList());
        }
        entries.flush();
        record(CatalogEntryType.PRACTICE, slug, before, snapshot(catalogService.practice(slug)));
    }

    private void resequence(List<CatalogOffer<CatalogPracticeDocument>> offers) {
        for (int i = 0; i < offers.size(); i++) {
            var entry = row(CatalogEntryType.PRACTICE, offers.get(i).slug());
            entry.setPosition(i);
            entries.save(entry);
        }
    }

    private static int nextPosition(EffectiveCatalog catalog, CatalogEntryType type, @Nullable String groupSlug) {
        List<? extends CatalogOffer<?>> entries = type == CatalogEntryType.PRACTICE
                ? catalog.practices().stream()
                        .filter(offer -> Objects.equals(offer.effective().groupSlug(), groupSlug))
                        .toList()
                : catalog.groups();
        return entries.stream().mapToInt(CatalogOffer::position).max().orElse(-1) + 1;
    }

    private String digest(Object definition) {
        return new CanonicalDigest().add(mapper.writeValueAsString(definition)).hex();
    }

    private CatalogSnapshot snapshot(CatalogOffer<?> offer) {
        return new CatalogSnapshot(
                offer.slug(),
                digest(offer.effective()),
                offer.base() == null ? null : digest(offer.base()),
                offer.position(),
                offer.excluded());
    }

    private void record(CatalogEntryType type, String slug, @Nullable CatalogSnapshot before, CatalogSnapshot after) {
        var entity = type == CatalogEntryType.PRACTICE
                ? ConfigAuditEntityType.CATALOG_PRACTICE
                : ConfigAuditEntityType.CATALOG_GROUP;
        audit.record(
                before == null
                        ? ConfigAuditEntry.instanceCreated(entity, slug, after)
                        : ConfigAuditEntry.instanceUpdated(entity, slug, before, after));
    }
}
