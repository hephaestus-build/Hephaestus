package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.checkin.CheckInRejectedException.Reason;
import de.tum.cit.aet.hephaestus.mentor.memory.PersonalGoals;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckInRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The account's check-ins. Each change binds the owner and holds the account's record write fence first, as the
 * personal goal does. Pause and Resume reverse each other, Stop is final, and a schedule edit keeps the check-in's id.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CheckIns {
    /** {@code HH:mm}, 00:00 to 23:59. */
    static final String LOCAL_TIME = "^([01][0-9]|2[0-3]):[0-5][0-9]$";

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final MentorCheckInRepository checkIns;
    private final OwnerScope owners;
    private final Removals removals;
    private final PersonalGoals goals;
    private final Clock clock;

    /** Newest first; {@code []} when none. */
    @Transactional(readOnly = true)
    public List<CheckInDTO> list(PersonAct act) {
        long account = owners.fromPrincipal(act);
        Instant now = clock.instant();
        return checkIns.findByAccountIdOrderByCreatedAtDescIdDesc(account).stream()
                .map(checkIn -> view(checkIn, now))
                .toList();
    }

    /**
     * Agrees a new active check-in. A repeated request id returns the first check-in unchanged. A check-in about the goal
     * links the goal that the account keeps now, under the goal's own lock, so a concurrent Forget deletes it.
     */
    @Transactional
    public CheckInDTO create(PersonAct act, CreateCheckInRequestDTO request) {
        long account = admitWrite(act);
        ZoneId zone = zone(request.timeZone());
        checkIns.lockCreates(account);
        Instant now = clock.instant();
        var existing = checkIns.findByAccountIdAndRequestId(account, request.requestId());
        if (existing.isPresent()) return view(existing.get(), now);
        @Nullable UUID goal = null;
        if (request.aboutGoal()) {
            goal = goals.lockKeptGoalId(account);
            if (goal == null) throw new CheckInRejectedException(Reason.NO_GOAL);
        }
        var checkIn = new MentorCheckIn(
                account,
                request.requestId(),
                goal,
                request.weekday(),
                LocalTime.parse(request.localTime(), HH_MM),
                zone,
                now);
        return view(checkIns.saveAndFlush(checkIn), now);
    }

    /**
     * Proof that the caller's transaction admitted the account for a first agreement save. Only {@link CheckIns}
     * creates one, so the reflection write cannot run without it.
     */
    static final class Admission {
        private final long account;

        private Admission(long account) {
            this.account = account;
        }

        long account() {
            return account;
        }
    }

    /**
     * Admits a first agreement save once for its whole transaction: the account's identity locks, then the account
     * row for update, in the order that erasure takes them. The reflection write uses this admission and does not scan
     * the identities again: a second scan, made while the row is held, could find an identity linked since the first
     * scan and wait on that identity's erasure lock while the erasure waits for the row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Admission admitAgreement(PersonAct act) {
        long account = owners.fromPrincipal(act);
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD_UPDATE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account cannot answer the choices.");
        }
        return new Admission(account);
    }

    /**
     * The running weekly reflection, or a new active one, for a first agreement save. The check is made under the
     * account's create lock, so a retry, a lost response or a second tab of the save finds the reflection that the save
     * wrote instead of adding another. It does not limit {@link #create}: a person may agree several weekly check-ins.
     * A check-in about the goal is not a reflection. It runs in the admitted transaction, so the reflection commits
     * with the caller's other writes or not at all.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public CheckInDTO agreeReflection(Admission admission, ReflectionScheduleDTO schedule) {
        long account = admission.account();
        ZoneId zone = zone(schedule.timeZone());
        checkIns.lockCreates(account);
        Instant now = clock.instant();
        var running = checkIns.findByAccountIdOrderByCreatedAtDescIdDesc(account).stream()
                .filter(checkIn -> checkIn.getGoalId() == null && checkIn.getState() != MentorCheckIn.State.STOPPED)
                .findFirst();
        if (running.isPresent()) return view(running.get(), now);
        var reflection = new MentorCheckIn(
                account,
                UUID.randomUUID(),
                null,
                schedule.weekday(),
                LocalTime.parse(schedule.localTime(), HH_MM),
                zone,
                now);
        return view(checkIns.saveAndFlush(reflection), now);
    }

    /**
     * Pause, Resume, Stop or a schedule edit. A stopped check-in refuses every change, and a stale revision changes
     * nothing. A request that changes nothing returns the check-in as it is.
     */
    @Transactional
    public CheckInDTO update(PersonAct act, UUID id, UpdateCheckInRequestDTO request) {
        long account = admitWrite(act);
        @Nullable ZoneId zone = request.timeZone() == null ? null : zone(request.timeZone());
        var checkIn = checkIns.lockByAccountIdAndId(account, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such check-in."));
        if (checkIn.getState() == MentorCheckIn.State.STOPPED) {
            throw new CheckInRejectedException(Reason.STOPPED);
        }
        if (checkIn.getRevision() != request.revision()) throw new CheckInRejectedException(Reason.STALE_REVISION);
        Instant now = clock.instant();
        boolean changed = checkIn.change(
                MentorCheckIn.State.valueOf(request.state().name()),
                request.weekday(),
                request.localTime() == null ? null : LocalTime.parse(request.localTime(), HH_MM),
                zone,
                now);
        return view(changed ? checkIns.saveAndFlush(checkIn) : checkIn, now);
    }

    private long admitWrite(PersonAct act) {
        long account = owners.fromPrincipal(act);
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This account cannot change a check-in.");
        }
        return account;
    }

    /** A region id only: an offset such as {@code +01:00} has no daylight-saving rules to keep the local time by. */
    private static ZoneId zone(String id) {
        if (!ZoneId.getAvailableZoneIds().contains(id)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown time zone.");
        }
        return ZoneId.of(id);
    }

    private static CheckInDTO view(MentorCheckIn checkIn, Instant now) {
        var state = CheckInState.valueOf(checkIn.getState().name());
        return new CheckInDTO(
                checkIn.getId(),
                state,
                checkIn.getGoalId() != null,
                checkIn.getWeekday(),
                checkIn.getLocalTime().format(HH_MM),
                checkIn.getTimeZone(),
                state == CheckInState.ACTIVE ? checkIn.schedule().nextAfter(now) : null,
                checkIn.getRevision());
    }
}
