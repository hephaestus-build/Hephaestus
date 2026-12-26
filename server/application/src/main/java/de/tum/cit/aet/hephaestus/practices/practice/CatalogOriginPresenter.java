package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogEntryState;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.catalog.EffectiveCatalog;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.dto.CatalogOriginDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.FeedbackModeAssignmentDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeGroupDTO;
import de.tum.cit.aet.hephaestus.practices.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionMerge;
import de.tum.cit.aet.hephaestus.practices.version.PracticeIdentities;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.SourceContractPins;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeIdentityDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionDTO;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@ConditionalOnServerRole
public class CatalogOriginPresenter {
    private final PracticeDeletionTags tags;
    private final CatalogService catalog;
    private final PracticeReviewDigest digest;
    private final PracticeVersionService versions;
    private final SourceContractPins pins;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final PracticeVersionRepository versionRepository;
    private final AccountReferenceService accountReferences;

    public PracticeVersionDTO viewCurrent(Practice practice) {
        return Objects.requireNonNull(
                currentViews(Objects.requireNonNull(practice.getWorkspace().getId()), List.of(practice))
                        .get(practice.getId()));
    }

    public List<PracticeVersionDTO> history(Practice practice) {
        long workspaceId = Objects.requireNonNull(practice.getWorkspace().getId());
        var rows = versionRepository.findByWorkspaceIdAndPracticeIdAndProposedFalseOrderByNumberAsc(
                workspaceId, practice.getId());
        var creators = creators(workspaceId, rows);
        List<PracticeVersionDTO> history = new ArrayList<>();
        PracticeVersion previous = null;
        for (PracticeVersion version : rows) {
            var comparison = previous == null
                    ? null
                    : new PracticeVersionRepository.PreviousDefinition(
                            Objects.requireNonNull(version.getId()),
                            previous.getDefinition(),
                            previous.getReviewDigest());
            history.add(versions.view(version, comparison, createdBy(version, creators)));
            previous = version;
        }
        return history.reversed();
    }

    private Map<Long, AccountRefDTO> creators(long workspaceId, List<PracticeVersion> rows) {
        return accountReferences.references(
                workspaceId,
                rows.stream()
                        .map(PracticeVersion::getCreatedByAccountId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
    }

    private static @Nullable AccountRefDTO createdBy(PracticeVersion version, Map<Long, AccountRefDTO> creators) {
        var id = version.getCreatedByAccountId();
        return id == null ? null : creators.get(id);
    }

    private Map<Long, PracticeVersionDTO> currentViews(long workspaceId, List<Practice> practices) {
        if (practices.isEmpty()) return Map.of();
        var current = practices.stream().map(Practice::getCurrentVersion).toList();
        var previous = versionRepository
                .previousDefinitions(
                        workspaceId,
                        current.stream()
                                .map(version -> Objects.requireNonNull(version.getId()))
                                .toList())
                .stream()
                .collect(Collectors.toMap(PracticeVersionRepository.PreviousDefinition::currentVersionId, row -> row));
        var creators = creators(workspaceId, current);
        return practices.stream()
                .collect(Collectors.toMap(practice -> Objects.requireNonNull(practice.getId()), practice -> {
                    var version = practice.getCurrentVersion();
                    return versions.view(version, previous.get(version.getId()), createdBy(version, creators));
                }));
    }

    public PracticeDTO present(Long workspaceId, Practice practice) {
        return presentPractices(workspaceId, List.of(practice)).getFirst();
    }

    private PracticeDTO present(
            Practice practice,
            @Nullable EffectiveCatalog effectiveCatalog,
            @Nullable FeedbackMode mode,
            boolean workspaceWorkCopy,
            PracticeVersionDTO current,
            String etag) {
        var effective = FeedbackModeResolver.resolvePractice(practice, mode);
        var identity = identity(practice.getCurrentVersion());
        return new PracticeDTO(
                EntityTagPrecondition.format(etag),
                practice.getId().toString(),
                practice.getSlug(),
                practice.getKind().value(),
                current,
                practice.getGroup() == null ? null : practice.getGroup().getSlug(),
                practice.getPosition(),
                practice.getState(),
                new FeedbackModeAssignmentDTO(
                        practice.getFeedbackMode(),
                        effective.mode(),
                        effective.source(),
                        practice.isWorkCopyEnabled(),
                        FeedbackModeResolver.workCopyOn(practice, mode, workspaceWorkCopy)),
                origin(practice, effectiveCatalog),
                identity,
                identity != null && PracticeIdentities.portable(identity.key()),
                practice.getCreatedAt(),
                practice.getUpdatedAt());
    }

    private static @Nullable PracticeIdentityDTO identity(PracticeVersion version) {
        String key = version.getIdentityKey();
        String comparabilityClass = version.getComparabilityClass();
        return key == null || comparabilityClass == null ? null : new PracticeIdentityDTO(key, comparabilityClass);
    }

    public PracticeGroupDTO present(Long workspaceId, PracticeGroup group) {
        return presentGroups(workspaceId, List.of(group)).getFirst();
    }

    private PracticeGroupDTO present(
            PracticeGroup group,
            @Nullable EffectiveCatalog effectiveCatalog,
            @Nullable FeedbackMode mode,
            boolean workspaceWorkCopy,
            String etag) {
        var effective = FeedbackModeResolver.resolveGroup(group, mode);
        String source = group.getCatalogSlug();
        var offer = source == null
                ? null
                : Objects.requireNonNull(effectiveCatalog).group(source).orElse(null);
        var current = new GroupDefinition(group.getName(), group.getDescription(), group.getIcon(), group.getColor());
        CatalogEntryState state = source == null
                ? CatalogEntryState.YOURS
                : offer == null
                        ? CatalogEntryState.NO_LONGER_SHIPPED
                        : Objects.equals(current, offer.effective())
                                ? CatalogEntryState.FROM_HEPHAESTUS
                                : Objects.equals(group.getCatalogBase(), offer.effective())
                                        ? CatalogEntryState.EDITED_HERE
                                        : CatalogEntryState.UPDATE_WAITING;
        return new PracticeGroupDTO(
                EntityTagPrecondition.format(etag),
                group.getId().toString(),
                group.getSlug(),
                group.getName(),
                group.getDescription(),
                group.getIcon(),
                group.getColor(),
                group.getPosition(),
                group.isShownToPeople(),
                new FeedbackModeAssignmentDTO(
                        group.getFeedbackMode(),
                        effective.mode(),
                        effective.source(),
                        group.isWorkCopyEnabled(),
                        FeedbackModeResolver.workCopyOnFollowing(group, mode, workspaceWorkCopy)),
                new CatalogOriginDTO(source, state, List.of(), null),
                group.getCreatedAt(),
                group.getUpdatedAt());
    }

    public List<PracticeDTO> presentPractices(Long workspaceId, List<Practice> practices) {
        var effectiveCatalog = practices.stream().anyMatch(practice -> practice.getCatalogSlug() != null)
                ? catalog.effectiveCatalog()
                : null;
        var mode = defaults.rawDefaultFeedbackMode(workspaceId);
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        var current = currentViews(workspaceId, practices);
        var histories = tags.histories(
                workspaceId,
                practices.stream().map(Practice::getId).toList(),
                practices.stream()
                        .filter(practice -> practice.getState() == PracticeState.DRAFT)
                        .map(Practice::getId)
                        .collect(Collectors.toSet()));
        return practices.stream()
                .map(practice -> present(
                        practice,
                        effectiveCatalog,
                        mode,
                        workspaceWorkCopy,
                        Objects.requireNonNull(current.get(practice.getId())),
                        tags.practice(practice, histories)))
                .toList();
    }

    public List<PracticeGroupDTO> presentGroups(Long workspaceId, List<PracticeGroup> groups) {
        var effectiveCatalog =
                groups.stream().anyMatch(group -> group.getCatalogSlug() != null) ? catalog.effectiveCatalog() : null;
        var mode = defaults.rawDefaultFeedbackMode(workspaceId);
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        var members = tags.members(
                workspaceId, groups.stream().map(PracticeGroup::getId).toList());
        return groups.stream()
                .map(group -> present(
                        group,
                        effectiveCatalog,
                        mode,
                        workspaceWorkCopy,
                        tags.group(group, mode, workspaceWorkCopy, members)))
                .toList();
    }

    private CatalogOriginDTO origin(Practice practice, @Nullable EffectiveCatalog effectiveCatalog) {
        String source = practice.getCatalogSlug();
        CatalogPracticeDocument base = practice.getCatalogBase();
        if (source == null) return new CatalogOriginDTO(null, CatalogEntryState.YOURS, List.of(), null);
        var current = pins.comparable(versions.definitionOf(practice.getCurrentVersion()));
        var comparableBase = base == null ? null : pins.comparable(base.definition());
        var edits = Arrays.stream(PracticeDefinitionField.values())
                .filter(field -> comparableBase == null
                        || !Objects.equals(
                                PracticeDefinitionMerge.value(field, comparableBase),
                                PracticeDefinitionMerge.value(field, current)))
                .toList();
        var offer = Objects.requireNonNull(effectiveCatalog).practice(source).orElse(null);
        CatalogEntryState state = offer == null
                ? CatalogEntryState.NO_LONGER_SHIPPED
                : current.equals(pins.comparable(offer.effective().definition()))
                        ? CatalogEntryState.FROM_HEPHAESTUS
                        : pins.same(base, offer.effective())
                                ? CatalogEntryState.EDITED_HERE
                                : CatalogEntryState.UPDATE_WAITING;
        return new CatalogOriginDTO(
                source,
                state,
                base == null ? List.of() : edits,
                offer == null ? null : digest.of(offer.effective().definition()));
    }
}
