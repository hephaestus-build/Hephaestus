package de.tum.cit.aet.hephaestus.plans.steps;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceJoinDate;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.plans.programs.PersonProgram;
import de.tum.cit.aet.hephaestus.plans.programs.PersonProgram.OwnStep;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocument;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDocuments;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPerson.Role;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPersonRepository;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramReads;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramRepository;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramSchedule;
import de.tum.cit.aet.hephaestus.plans.steps.OwnProgramDTO.OwnStepDTO;
import de.tum.cit.aet.hephaestus.plans.steps.PlanStepRepository.Changed;
import de.tum.cit.aet.hephaestus.plans.steps.PlanStepRepository.Seen;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a member of a workspace sees of its programs, and what they change for themself. They see the published
 * programs that are for them or that name them as the contact: the database function {@code own_programs} decides it.
 * No answer says that a program is for named people. A program that is not for the member reads as one that does not exist.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class OwnPrograms {
    private final ProgramRepository programs;
    private final ProgramPersonRepository people;
    private final PlanStepRepository changes;
    private final ProgramDocuments documents;
    private final AccountSummaryQuery accounts;
    private final Removals removals;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceJoinDate joinDate;
    private final Clock clock;

    /** The programs by their start, their name and their ID. The order depends on nothing that a member does not see. */
    @Transactional(readOnly = true)
    public List<OwnProgramDTO> list(long workspaceId, long accountId) {
        return seen(workspaceId, accountId);
    }

    /**
     * One of the programs that {@link #list} gives. It does the same work for a program that the member may not see and for one
     * that is absent.
     */
    @Transactional(readOnly = true)
    public OwnProgramDTO get(long workspaceId, UUID programId, long accountId) {
        return seen(workspaceId, accountId).stream()
                .filter(own -> own.id().equals(programId))
                .findFirst()
                .orElseThrow(OwnPrograms::notFound);
    }

    /**
     * Replaces what the member says about one step. An open step without later days that is not left out is as in
     * the program, so it keeps no row: this is how a member takes a change back. A repeat changes nothing.
     */
    public OwnProgramDTO setStep(
            long workspaceId,
            UUID programId,
            String step,
            long accountId,
            OwnStepStatus status,
            boolean leftOut,
            int daysLater) {
        owners.ofJob(accountId);
        if (!workspaceLocks.holdActive(workspaceId)) throw notFound();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot change a program now.");
        }
        var seen = changes.findSeen(workspaceId, programId).stream()
                .filter(program -> program.programId().equals(programId))
                .toList();
        if (seen.isEmpty()) throw notFound();
        if (documents.read(seen.getFirst().document()).steps().stream()
                .noneMatch(candidate -> candidate.key().equals(step))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This program has no such step.");
        }
        if (status == OwnStepStatus.OPEN && !leftOut && daysLater == 0) {
            changes.delete(workspaceId, accountId, programId, step);
        } else {
            changes.save(
                    accountId,
                    new Changed(
                            workspaceId,
                            programId,
                            step,
                            daysLater,
                            leftOut,
                            status == OwnStepStatus.DONE ? now() : null));
        }
        return describe(workspaceId, accountId, seen).getFirst();
    }

    /**
     * Takes the member's own name off the program as its contact, whatever state the program is in. Without such a name it
     * changes nothing and gives the same answer. The next change by an admin who still saw the name gets a conflict.
     */
    public void removeOwnContact(long workspaceId, UUID programId, long accountId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw notFound();
        owners.ofWorkspaceJob(workspaceId);
        programs.lock(workspaceId, programId)
                .filter(program -> people.deleteOne(workspaceId, programId, Role.CONTACT, accountId) > 0)
                .ifPresent(program -> program.changed(now()));
    }

    private List<OwnProgramDTO> seen(long workspaceId, long accountId) {
        owners.ofJob(accountId);
        return describe(workspaceId, accountId, changes.findSeen(workspaceId, null));
    }

    private List<OwnProgramDTO> describe(long workspaceId, long accountId, List<Seen> seen) {
        Instant joinedAt = joinDate.joinedAt(workspaceId, accountId).orElseThrow(OwnPrograms::notFound);
        var own = new HashMap<UUID, Map<String, OwnStep>>();
        for (var change : changes.findOwn(workspaceId, accountId)) {
            own.computeIfAbsent(change.programId(), program -> new HashMap<>())
                    .put(change.step(), new OwnStep(change.daysLater(), change.leftOut(), change.doneAt()));
        }
        var contacts = accounts.findAllByIds(
                seen.stream().map(Seen::contactId).filter(Objects::nonNull).collect(Collectors.toSet()));
        return seen.stream()
                .map(program -> describe(
                        program.programId(),
                        documents.read(program.document()),
                        joinedAt,
                        program.addedAt(),
                        own.getOrDefault(program.programId(), Map.of()),
                        accountId,
                        program.contactId() == null ? null : contacts.get(program.contactId())))
                .sorted(Comparator.comparing(
                                (OwnProgramDTO program) -> program.program().startsOn())
                        .thenComparing(program -> program.program().name())
                        .thenComparing(OwnProgramDTO::id))
                .toList();
    }

    private static OwnProgramDTO describe(
            UUID id,
            ProgramDocument program,
            Instant joinedAt,
            @Nullable Instant addedAt,
            Map<String, OwnStep> own,
            long accountId,
            AccountSummaryQuery.@Nullable AccountSummary contact) {
        var person = new PersonProgram(
                joinedAt.atZone(program.timeZone()).toLocalDate(),
                addedAt == null ? null : addedAt.atZone(program.timeZone()).toLocalDate(),
                false,
                own);
        return new OwnProgramDTO(
                id,
                program,
                program.steps().stream()
                        .map(step -> describe(
                                step.key(),
                                ProgramSchedule.dueOn(program, person, step.key()),
                                person.step(step.key())))
                        .toList(),
                contact == null ? null : contact.displayName(),
                contact != null && contact.id() == accountId);
    }

    private static OwnStepDTO describe(String key, LocalDate date, OwnStep own) {
        return new OwnStepDTO(
                key,
                date.minusDays(own.daysLater()),
                date,
                own.daysLater(),
                own.doneAt() == null ? OwnStepStatus.OPEN : OwnStepStatus.DONE,
                own.leftOut(),
                own.doneAt());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static ResponseStatusException notFound() {
        return ProgramReads.notFound();
    }
}
