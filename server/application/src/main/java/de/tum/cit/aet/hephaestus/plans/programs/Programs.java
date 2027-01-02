package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPerson.Role;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.MentoringProblems;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * What the admins of a workspace do with its programs (ADR 0196). Nothing here writes to a person: a published
 * program only becomes visible.
 *
 * <p>Each change takes its locks from the workspace over the people whom it adds to the program. It names the revision that
 * the admin saw. Thus, of two changes at the same time one gets a conflict, and no change is lost.
 */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
class Programs {
    private static final int MOST_PROGRAMS = 100;

    private final ProgramRepository programs;
    private final ProgramVersionRepository versions;
    private final ProgramPersonRepository people;
    private final ProgramDocuments documents;
    private final ProgramReads reads;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaceLocks;
    private final Removals removals;
    private final AuditLog audit;
    private final Clock clock;

    /** A new program for the workspace. Only admins see it until one of them publishes it. */
    public ProgramDTO create(long workspaceId, ProgramDocument draft, long admin) {
        hold(workspaceId);
        holdAuthor(admin);
        if (programs.countByWorkspaceId(workspaceId) >= MOST_PROGRAMS) {
            throw refused("This workspace has " + MOST_PROGRAMS + " programs. Delete one before you create another.");
        }
        var program = programs.save(new Program(workspaceId, documents.write(draft), admin, now()));
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.PROGRAM, program.getId(), workspaceId, snapshot(program)));
        return reads.describe(program);
    }

    /** Saves the draft, also with problems. People keep the published version. */
    public ProgramDTO saveDraft(long workspaceId, UUID programId, long revision, ProgramDocument draft, long admin) {
        var json = documents.write(draft);
        hold(workspaceId);
        holdAuthor(admin);
        return change(workspaceId, programId, revision, program -> {
            if (documents.read(program.getDraft()).equals(draft)) return false;
            program.write(json, admin);
            return true;
        });
    }

    /**
     * Makes the draft the version that people see. A draft that the newest version already holds gets no new number: the
     * version becomes visible again.
     */
    public ProgramDTO publish(long workspaceId, UUID programId, long revision, long admin) {
        hold(workspaceId);
        holdAuthor(admin);
        return change(workspaceId, programId, revision, program -> {
            var draft = documents.read(program.getDraft());
            var problems = reads.problems(program, draft);
            if (!problems.isEmpty()) {
                throw refused("This draft still has problems. The first one: "
                        + problems.getFirst().message());
            }
            if (program.getAudience() == ProgramAudience.NAMED_PEOPLE
                    && named(program, Role.AUDIENCE).isEmpty()) {
                throw refused("This program is for named people, and it names nobody. Name at least one person first.");
            }
            var newest = versions.findFirstByWorkspaceIdAndIdProgramIdOrderByIdNumberDesc(workspaceId, programId)
                    .orElse(null);
            int number;
            if (newest != null && documents.read(newest.getDocument()).equals(draft)) {
                number = newest.getId().number();
            } else {
                number = newest == null ? 1 : newest.getId().number() + 1;
                versions.save(new ProgramVersion(program, number, now()));
            }
            if (Integer.valueOf(number).equals(program.getPublishedVersion())) return false;
            program.setPublishedVersion(number);
            replace(program, Role.PUBLISHER, Set.of(admin), Set.of(admin));
            return true;
        });
    }

    /** People no longer see the program. Publishing it again reverses this. */
    public ProgramDTO withdraw(long workspaceId, UUID programId, long revision) {
        hold(workspaceId);
        return change(workspaceId, programId, revision, program -> {
            if (program.getPublishedVersion() == null) return false;
            program.setPublishedVersion(null);
            return true;
        });
    }

    /** Changes at once who sees the program, also while it is published. */
    public ProgramDTO setAudience(
            long workspaceId, UUID programId, long revision, ProgramAudience audience, Set<Long> accountIds) {
        hold(workspaceId);
        var admitted = admit(workspaceId, programId, Role.AUDIENCE, accountIds);
        return change(workspaceId, programId, revision, program -> {
            if (audience == ProgramAudience.WORKSPACE && !accountIds.isEmpty()) {
                throw refused("A program for the whole workspace names nobody. Leave the list of people empty.");
            }
            if (audience == ProgramAudience.NAMED_PEOPLE
                    && accountIds.isEmpty()
                    && program.getPublishedVersion() != null) {
                throw refused("This program is published. Name at least one person, or withdraw the program first.");
            }
            boolean changed =
                    replace(program, Role.AUDIENCE, accountIds, admitted) || program.getAudience() != audience;
            program.setAudience(audience);
            return changed;
        });
    }

    /** Changes at once whom people can ask, also while the program is published. */
    public ProgramDTO setContact(long workspaceId, UUID programId, long revision, long accountId) {
        hold(workspaceId);
        var contact = Set.of(accountId);
        var admitted = admit(workspaceId, programId, Role.CONTACT, contact);
        return change(workspaceId, programId, revision, program -> replace(program, Role.CONTACT, contact, admitted));
    }

    /** Takes the contact off at once, also while the program is published. */
    public ProgramDTO removeContact(long workspaceId, UUID programId, long revision) {
        hold(workspaceId);
        return change(workspaceId, programId, revision, program -> replace(program, Role.CONTACT, Set.of(), Set.of()));
    }

    /** Deletes the program with its versions and its names. */
    public void delete(long workspaceId, UUID programId, long revision) {
        hold(workspaceId);
        var program = lock(workspaceId, programId, revision);
        audit.record(
                ConfigAuditEntry.deleted(ConfigAuditEntityType.PROGRAM, programId, workspaceId, snapshot(program)));
        programs.delete(program);
    }

    /** @param change says whether it changed anything. A change of nothing leaves the revision as it is. */
    private ProgramDTO change(long workspaceId, UUID programId, long revision, Predicate<Program> change) {
        var program = lock(workspaceId, programId, revision);
        var before = snapshot(program);
        if (change.test(program)) {
            program.changed(now());
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.PROGRAM, programId, workspaceId, before, snapshot(program)));
        }
        return reads.describe(program);
    }

    private void hold(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw ProgramReads.notFound();
        owners.ofWorkspaceJob(workspaceId);
    }

    /** The admin's name goes beside the program. An erasure that runs at the same time then waits, or refuses this. */
    private void holdAuthor(long admin) {
        if (!removals.holdForAccount(admin, Removals.AccountWrite.RECORD)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your account cannot change a program now.");
        }
    }

    private Program lock(long workspaceId, UUID programId, long revision) {
        var program = programs.lock(workspaceId, programId).orElseThrow(ProgramReads::notFound);
        if (program.getRevision() != revision) throw changedSinceShown();
        return program;
    }

    /**
     * Holds the accounts and the memberships of the people whom the program does not name yet. Every refusal is the same, so
     * it tells nothing about an account. It holds everybody's keys before the first account row, as an erasure does, and
     * asks only whether the program exists: an entity read here would hide a change that {@link #lock} waits for.
     */
    private Set<Long> admit(long workspaceId, UUID programId, Role role, Set<Long> wanted) {
        if (!programs.existsByWorkspaceIdAndId(workspaceId, programId)) throw ProgramReads.notFound();
        var added = new TreeSet<>(wanted);
        added.removeAll(ProgramReads.named(people.findOfProgram(workspaceId, programId), role));
        removals.holdAccountsBeforeAdmission(added);
        for (long account : added) {
            if (!holdAccount(role, account) || !workspaceLocks.holdMember(workspaceId, account)) {
                throw refused(
                        role == Role.CONTACT
                                ? "Choose a member of this workspace who has signed in to Hephaestus."
                                : "Name only people who are members of this workspace now.");
            }
        }
        return added;
    }

    /** A person can be in the audience before they sign in for the first time. A contact must be able to say no. */
    private boolean holdAccount(Role role, long account) {
        return removals.holdForAccount(account, Removals.AccountWrite.RECORD)
                || (role == Role.AUDIENCE && removals.holdForAccount(account, Removals.AccountWrite.CONTENT));
    }

    /** Writes only the difference, so it never brings back somebody who left or was erased since {@link #admit}. */
    private boolean replace(Program program, Role role, Set<Long> wanted, Set<Long> admitted) {
        var added = new HashSet<>(wanted);
        added.removeAll(named(program, role));
        if (!admitted.containsAll(added)) throw changedSinceShown();
        int removed = people.deleteAllBut(program.getWorkspaceId(), program.getId(), role.name(), array(wanted));
        int inserted = added.isEmpty()
                ? 0
                : people.insert(program.getWorkspaceId(), program.getId(), role.name(), array(added), now());
        return removed + inserted > 0;
    }

    private Set<Long> named(Program program, Role role) {
        return ProgramReads.named(people.findOfProgram(program.getWorkspaceId(), program.getId()), role);
    }

    private static Long[] array(Set<Long> accountIds) {
        return accountIds.toArray(Long[]::new);
    }

    private ProgramAuditSnapshot snapshot(Program program) {
        var rows = people.findOfProgram(program.getWorkspaceId(), program.getId());
        return new ProgramAuditSnapshot(
                documents.read(program.getDraft()).name(),
                program.getRevision(),
                program.getAudience(),
                ProgramReads.named(rows, Role.AUDIENCE).size(),
                !ProgramReads.named(rows, Role.CONTACT).isEmpty(),
                program.getPublishedVersion());
    }

    /** As the database stores it, so an answer shows the same time as a later read. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static ErrorResponseException changedSinceShown() {
        return new ErrorResponseException(HttpStatus.CONFLICT, MentoringProblems.changedSinceShown("program"), null);
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
