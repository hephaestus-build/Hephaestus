package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningEntryChanged;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowSettingRepository.Setting;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.ChangeWorkflowSettingDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.WorkflowSettingDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.WorkflowSettingDTO.WorkflowEventDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.WorkflowSettingDTO.WorkflowPracticeDTO;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * An admin turns a Workflow off and on, or only some of the events that start it. A Review that was asked for before
 * goes on. No later event catches up what was not reviewed while the Workflow was off.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkflowSettings {
    private final WorkflowSettingRepository settings;
    private final WorkflowVersionService versions;
    private final LearningEntries entries;
    private final WorkspaceLocks workspaces;
    private final AuditLog audit;
    private final Clock clock;

    List<WorkflowSettingDTO> all(long workspaceId) {
        return settings.all(workspaceId).stream().map(WorkflowSettings::dto).toList();
    }

    @Transactional
    public WorkflowSettingDTO change(long workspaceId, String workflow, ChangeWorkflowSettingDTO change) {
        var before = require(workspaceId, workflow);
        var on = change.on();
        if (on != null && on != before.on()) {
            if (on) settings.turnOn(workspaceId, workflow);
            else settings.turnOff(workspaceId, workflow, clock.instant());
        }
        var events = change.events();
        if (events != null) {
            if (!before.events().containsAll(events))
                throw new InvalidInputException("This workflow does not start at each of these events.");
            settings.eventsOff(
                    workspaceId,
                    workflow,
                    before.events().stream()
                            .filter(event -> !events.contains(event))
                            .toList());
        }
        var after = require(workspaceId, workflow);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.REVIEW_WORKFLOW,
                workflow,
                workspaceId,
                WorkflowSettingSnapshot.of(before),
                WorkflowSettingSnapshot.of(after)));
        return dto(after);
    }

    /**
     * Makes the Workflow that checks work of this kind against a practice of the workspace, and turns it on. Asked again,
     * it takes back what an admin edited by hand, and another kind of work replaces the earlier one.
     */
    @Transactional
    public WorkflowSettingDTO checkAgainst(long workspaceId, String practiceKey, String itemKind) {
        if (workspaces.lockActive(workspaceId).isEmpty()) throw new EntityNotFoundException("Practice", practiceKey);
        var practice = entries.withKeys(workspaceId, List.of(practiceKey)).stream()
                .filter(entry -> entry.type() == LearningType.PRACTICE)
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Practice", practiceKey));
        if (practice.state() == LearningState.ARCHIVED)
            throw new InvalidInputException("This practice is archived. Use it again first.");
        var own = settings.madeFrom(workspaceId, practice.id());
        for (var other : settings.all(workspaceId)) {
            if (own.filter(other.key()::equals).isEmpty()
                    && other.practices().stream().anyMatch(one -> one.key().equals(practiceKey)))
                throw new InvalidInputException("The workflow “" + other.name()
                        + "” already checks work against this practice. Turn it on or edit it.");
        }
        var workflow = own.orElseGet(
                () -> settings.isTaken(workspaceId, practiceKey) ? "practice-" + practice.id() : practiceKey);
        var before = settings.lock(workspaceId, workflow).orElse(null);
        settings.use(workspaceId, workflow, made(workspaceId, workflow, itemKind, practice.versionId()), true);
        var after = require(workspaceId, workflow);
        var snapshot = WorkflowSettingSnapshot.of(after);
        audit.record(
                before == null
                        ? ConfigAuditEntry.created(
                                ConfigAuditEntityType.REVIEW_WORKFLOW, workflow, workspaceId, snapshot)
                        : ConfigAuditEntry.updated(
                                ConfigAuditEntityType.REVIEW_WORKFLOW,
                                workflow,
                                workspaceId,
                                WorkflowSettingSnapshot.of(before),
                                snapshot));
        return dto(after);
    }

    private long made(long workspaceId, String workflow, String itemKind, long practiceVersion) {
        var words = Objects.requireNonNull(
                entries.versions(workspaceId, List.of(practiceVersion)).get(practiceVersion));
        return versions.saveForPractice(workspaceId, workflow, itemKind, words)
                .orElseThrow(() -> new InvalidInputException("Choose the kind of work that the practice applies to."));
    }

    /** New words of a practice give each Workflow that asks by it a new version. A Review that runs keeps the earlier one. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onLearningEntryChanged(LearningEntryChanged changed) {
        long workspaceId = changed.workspaceId();
        for (var one : settings.following(workspaceId, changed.entryId())) {
            for (var practice : entries.withIds(workspaceId, List.of(changed.entryId()))) {
                if (practice.versionId() == one.practiceVersionId()) continue;
                long version = made(workspaceId, one.workflow(), one.itemKind(), practice.versionId());
                settings.use(workspaceId, one.workflow(), version, false);
            }
        }
        for (var one : settings.outdated(workspaceId, changed.entryId()))
            settings.replace(workspaceId, one, versions.renew(workspaceId, one.workflow(), one.version()));
    }

    private Setting require(long workspaceId, String workflow) {
        return settings.lock(workspaceId, workflow)
                .orElseThrow(() -> new EntityNotFoundException("Workflow", workflow));
    }

    private static WorkflowSettingDTO dto(Setting setting) {
        return new WorkflowSettingDTO(
                setting.key(),
                setting.name(),
                setting.itemKind(),
                setting.on(),
                setting.turnedOffAt(),
                setting.events().stream()
                        .map(event ->
                                new WorkflowEventDTO(event, !setting.eventsOff().contains(event)))
                        .toList(),
                setting.practices().stream()
                        .map(practice -> new WorkflowPracticeDTO(practice.key(), practice.name(), practice.archived()))
                        .toList(),
                setting.madeFrom(),
                setting.editedByHand());
    }

    private record WorkflowSettingSnapshot(boolean on, String itemKind, List<String> eventsOff)
            implements ConfigAuditSnapshot {
        static WorkflowSettingSnapshot of(Setting setting) {
            return new WorkflowSettingSnapshot(
                    setting.on(),
                    setting.itemKind(),
                    setting.eventsOff().stream().sorted().toList());
        }
    }
}
