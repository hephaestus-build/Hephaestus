package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.plans.goals.GoalDTO.GoalOutcomeDTO;
import de.tum.cit.aet.hephaestus.plans.goals.GoalDTO.GoalWorkspaceDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The goals of a person. Only they and their Mentor read them, and the Mentor reads them each time. */
@Service
@NamedInterface(name = "goals", propagate = false)
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class Goals {
    /** The Mentor reads each goal every time, so one long text must not fill its session. */
    static final int MAX_WORDS = 4000;

    private final GoalRepository goals;
    private final LearningEntries learning;
    private final Workspaces workspaces;
    private final OwnerScope owners;
    private final Removals removals;
    private final GoalRemovals removed;
    private final PersonDataErasureAudit audit;
    private final Clock clock;

    /** Every goal of the person, for the page of their account. */
    @Transactional(readOnly = true)
    public List<GoalDTO> list() {
        return view(owners.fromPrincipal(PersonAct.fromPrincipal()), _ -> true);
    }

    /** The goals that count in this workspace. */
    @Transactional(readOnly = true)
    public List<GoalDTO> listIn(long workspace) {
        return view(owners.fromPrincipal(PersonAct.fromPrincipal()), goal -> goal.countsIn(workspace));
    }

    /** Every goal of an account, for its export. */
    @Transactional(readOnly = true)
    public List<GoalDTO> ofAccount(long account) {
        owners.ofJob(account);
        return view(account, _ -> true);
    }

    /**
     * What the personal session of this account reads in this workspace. The session's door has checked that it is theirs.
     * An ended goal stays on the person's page, and no model gets it.
     */
    @Transactional(readOnly = true)
    public List<GoalDTO> forSession(long workspace, long account) {
        owners.ofJob(account);
        return view(account, goal -> goal.countsIn(workspace) && goal.getState() != Goal.State.ENDED);
    }

    private List<GoalDTO> view(long account, Predicate<Goal> wanted) {
        var stored = goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .filter(wanted)
                .toList();
        var names = learning.outcomeNames(stored.stream()
                .flatMap(goal -> Optional.ofNullable(goal.getOutcomeId()).stream())
                .toList());
        var homes = workspaces.findAll(stored.stream()
                .flatMap(goal -> Optional.ofNullable(goal.getWorkspaceId()).stream())
                .collect(Collectors.toSet()));
        return stored.stream()
                .map(goal -> new GoalDTO(
                        goal.getId(),
                        goal.getRevision(),
                        goal.getStartedBy(),
                        goal.getState(),
                        goal.getWords(),
                        goal.getOutcomeChosenAs(),
                        Optional.ofNullable(goal.getOutcomeId())
                                .map(names::get)
                                .map(one -> new GoalOutcomeDTO(one.key(), one.type(), one.name()))
                                .orElse(null),
                        Optional.ofNullable(goal.getWorkspaceId())
                                .map(id -> home(homes.get(id)))
                                .orElse(null),
                        goal.isEverywhere()))
                .toList();
    }

    private static GoalWorkspaceDTO home(@Nullable WorkspaceFacts workspace) {
        return workspace == null || workspace.state() == WorkspaceFacts.State.PURGED
                ? new GoalWorkspaceDTO(true, null, null)
                : new GoalWorkspaceDTO(false, workspace.slug(), workspace.displayName());
    }

    /**
     * The write fence of the account, then the key of its goals, in the order of the other person-owned writes. The
     * database withdraws the ready exports at the commit, after the rows of the goals. A deletion of a workspace takes
     * them in this order too.
     */
    private void lock(long account) {
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        goals.lockOwner(account);
    }

    private long lockOwn() {
        long account = owners.fromPrincipal(PersonAct.fromPrincipal());
        lock(account);
        return account;
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Your goals changed. Open them again before you save.");
    }

    /**
     * The ID is the server's, so a new record never has the ID of a deleted one.
     *
     * @param workspace where the person writes the goal, or null on the page of the account
     */
    public void add(@Nullable Long workspace, AddGoalRequestDTO value) {
        requireLength(value.words());
        var outcome = outcome(workspace, value.outcome());
        var content =
                content(given(value.words()), chosen(workspace, outcome), Boolean.TRUE.equals(value.everywhere()));
        long account = lockOwn();
        boolean there = goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .anyMatch(goal -> goal.getState() == Goal.State.ACTIVE
                        && Objects.equals(goal.getWords(), content.words())
                        && Objects.equals(goal.getOutcomeId(), idOf(content))
                        // The same words in a goal of another workspace do not show here.
                        && (goal.isEverywhere()
                                || (!content.everywhere() && Objects.equals(goal.getWorkspaceId(), workspace))));
        if (there) return;
        if (outcome != null && outcome.state() != LearningState.ACTIVE) throw notInUse();
        requireOneActive(account, null, idOf(content), Goal.State.ACTIVE);
        store(UUID.randomUUID(), account, Goal.StartedBy.PERSON, workspace, content, Goal.State.ACTIVE);
    }

    /**
     * A field that the change leaves out stays. An empty one is removed. Another outcome is a new goal, because the person
     * chooses it in its workspace.
     */
    public void save(UUID id, SaveGoalRequestDTO value) {
        requireLength(value.words());
        long account = lockOwn();
        var goal = goals.findByIdAndAccountId(id, account).orElseThrow(Goals::changed);
        if (goal.getRevision() != value.revision()) throw changed();
        var words = value.words() == null ? goal.getWords() : given(value.words());
        var chosen = value.outcome() == null ? goal.getOutcome() : null;
        boolean everywhere = value.everywhere() == null ? goal.isEverywhere() : value.everywhere();
        // The checks read the goals, and that writes a changed one. So nothing changes before them.
        var content = content(words, chosen, everywhere);
        requireOneActive(account, id, idOf(content), value.state());
        goal.change(content, value.state());
        goals.saveAndFlush(goal);
    }

    private static Goal.Content content(@Nullable String words, Goal.@Nullable Chosen outcome, boolean everywhere) {
        if (words == null && outcome == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Write a goal, or choose an outcome.");
        if (everywhere && outcome != null)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This goal names an outcome of its workspace. Take the outcome out first.");
        return new Goal.Content(words, outcome, everywhere);
    }

    /** Only for words that a change brings, so a change of the state alone is never refused. */
    private static void requireLength(@Nullable String words) {
        if (words != null && words.length() > MAX_WORDS)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Your text is longer than 4,000 characters. Shorten it and save again.");
    }

    private static @Nullable Long idOf(Goal.Content content) {
        var outcome = content.outcome();
        return outcome == null ? null : outcome.outcomeId();
    }

    private static @Nullable String given(@Nullable String text) {
        return text == null || text.isBlank() ? null : text;
    }

    /** Holds the outcome before the account, in the order in which the deletion of a workspace reaches the goals. */
    private LearningEntries.@Nullable Entry outcome(@Nullable Long workspace, @Nullable String key) {
        var wanted = given(key);
        if (wanted == null) return null;
        if (workspace == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the outcome in its workspace.");
        owners.ofWorkspaceJob(workspace);
        return learning.holdOutcome(workspace, wanted).orElseThrow(Goals::notInUse);
    }

    private static Goal.@Nullable Chosen chosen(@Nullable Long workspace, LearningEntries.@Nullable Entry outcome) {
        return workspace == null || outcome == null ? null : new Goal.Chosen(workspace, outcome.id(), outcome.name());
    }

    private static ResponseStatusException notInUse() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This workspace has no such outcome in use.");
    }

    private void requireOneActive(long account, @Nullable UUID goal, @Nullable Long outcome, Goal.State state) {
        if (outcome == null || state != Goal.State.ACTIVE) return;
        if (goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .anyMatch(one -> one.getState() == Goal.State.ACTIVE
                        && outcome.equals(one.getOutcomeId())
                        && !one.getId().equals(goal)))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "You already work on this outcome. Change that goal instead.");
    }

    private void store(
            UUID id,
            long account,
            Goal.StartedBy startedBy,
            @Nullable Long workspace,
            Goal.Content content,
            Goal.State state) {
        goals.saveAndFlush(new Goal(
                id,
                account,
                startedBy,
                workspace,
                content,
                state,
                clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }

    public void remove(UUID id, long revision) {
        long account = lockOwn();
        goals.findByIdAndAccountId(id, account)
                .ifPresentOrElse(
                        goal -> {
                            if (goal.getRevision() != revision) throw changed();
                            goals.delete(goal);
                            goals.flush();
                            removed.record(id);
                        },
                        () -> {
                            if (!removed.contains(id)) throw changed();
                        });
        audit.requestedByOwner(account);
    }

    /**
     * A goal that the Mentor writes after the person asked for it or agreed. Without an ID it starts a new goal, which
     * needs words and counts in the workspace of the session. A change without words keeps what the goal says. A goal
     * that the person removed stays removed, so the call can change nothing. Nor does it change a goal that
     * {@link #forSession} does not show in this workspace.
     */
    public void saveFromSession(
            long workspace, long account, @Nullable UUID id, String key, @Nullable String words, String stateName) {
        requireLength(words);
        var state = Goal.State.valueOf(stateName.toUpperCase(Locale.ROOT));
        owners.ofJob(account);
        lock(account);
        if (id == null) {
            var content = content(words, null, false);
            var made = madeBy(account, key);
            if (goals.findByIdAndAccountId(made, account).isPresent() || removed.contains(made)) return;
            store(made, account, Goal.StartedBy.HEPHAESTUS, workspace, content, state);
            return;
        }
        goals.findByIdAndAccountId(id, account)
                .filter(goal -> goal.countsIn(workspace))
                .ifPresent(goal -> {
                    // A session does not know outcomes. It changes the words and the state, and the rest stays.
                    requireOneActive(account, id, goal.getOutcomeId(), state);
                    var kept = words == null ? goal.getWords() : words;
                    goal.change(new Goal.Content(kept, goal.getOutcome(), goal.isEverywhere()), state);
                    goals.saveAndFlush(goal);
                });
    }

    /** The ID of what the Mentor makes comes from its call, so a repeated call never makes it twice. */
    private static UUID madeBy(long account, String key) {
        return UUID.nameUUIDFromBytes((account + "/" + key).getBytes(StandardCharsets.UTF_8));
    }
}
