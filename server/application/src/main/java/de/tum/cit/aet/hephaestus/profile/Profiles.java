package de.tum.cit.aet.hephaestus.profile;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.FeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalCompetencyDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.OwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoal;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoalRepository;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreference;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceOnItem;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceRepository;
import de.tum.cit.aet.hephaestus.profile.privacy.ProfileRemovalAdapter;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNote;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNoteRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** The profile of a person: their goals, how they want feedback, and their own note. Hephaestus reads it each time. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class Profiles {
    private final LearningGoalRepository goals;
    private final FeedbackPreferenceRepository preferences;
    private final OwnNoteRepository notes;
    private final LearningEntries learning;
    private final OwnerScope owners;
    private final Removals removals;
    private final ProfileRemovalAdapter removed;
    private final PersonDataErasureAudit audit;
    private final Clock clock;

    @Transactional(readOnly = true)
    public ProfileDTO read() {
        return view(owners.fromPrincipal(PersonAct.fromPrincipal()));
    }

    /**
     * What the personal session of this account reads in this workspace. The session's door has checked that it is theirs.
     * An ended goal stays on the person's page, and no model gets it. Nor does a goal without words: a session does not
     * know competencies. A goal of another workspace is not for the models of this one.
     */
    @Transactional(readOnly = true)
    public ProfileDTO forSession(long workspace, long account) {
        owners.ofJob(account);
        return view(
                account,
                goal -> isIn(workspace, goal)
                        && goal.getState() != LearningGoal.State.ENDED
                        && goal.getWords() != null);
    }

    /**
     * How the people whom the shared session of this item addresses want feedback: the author, whom its feedback plan
     * names, and who wrote to Hephaestus. Only for members whose account of the tool is linked. Never the rest of a
     * profile. The caller keeps the AI choice of each person.
     */
    @Transactional(readOnly = true)
    public List<FeedbackPreferenceOnItem> feedbackPreferencesOn(long workspace, long item) {
        owners.keepWorkspaceJob(workspace);
        return preferences.onItem(workspace, item);
    }

    /** The goals of this workspace, and those that belong to none. Never a goal of another workspace. */
    @Transactional(readOnly = true)
    public List<LearningGoalDTO> goalsIn(long workspace) {
        long account = owners.fromPrincipal(PersonAct.fromPrincipal());
        return goals(account, goal -> isIn(workspace, goal));
    }

    private static boolean isIn(long workspace, LearningGoal goal) {
        var named = goal.getWorkspaceId();
        return named == null || named == workspace;
    }

    private List<LearningGoalDTO> goals(long account, Predicate<LearningGoal> wanted) {
        var stored = goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .filter(wanted)
                .toList();
        var names = learning.competencyNames(stored.stream()
                .flatMap(goal -> Optional.ofNullable(goal.getCompetencyId()).stream())
                .toList());
        return stored.stream()
                .map(goal -> new LearningGoalDTO(
                        goal.getId(),
                        goal.getRevision(),
                        goal.getStartedBy(),
                        goal.getState(),
                        goal.getWords(),
                        goal.getCompetencyChosenAs(),
                        Optional.ofNullable(goal.getCompetencyId())
                                .map(names::get)
                                .map(one -> new LearningGoalCompetencyDTO(one.workspaceSlug(), one.key(), one.name()))
                                .orElse(null)))
                .toList();
    }

    private ProfileDTO view(long account) {
        return view(account, _ -> true);
    }

    private ProfileDTO view(long account, Predicate<LearningGoal> wanted) {
        return new ProfileDTO(
                goals(account, wanted),
                preferences.findByAccountIdOrderById(account).stream()
                        .map(one ->
                                new FeedbackPreferenceDTO(one.getId(), one.getOnKind(), one.getOnId(), one.getWords()))
                        .toList(),
                notes.findByAccountId(account)
                        .map(note -> new OwnNoteDTO(note.getId(), note.getRevision(), note.getText()))
                        .orElse(null));
    }

    /**
     * The write fence of the account, then the key of the profile, in the order of the other person-owned writes. The
     * database withdraws the ready exports at the commit, after the rows of the profile. A deletion of a competency
     * takes them in this order too.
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

    public static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Your profile changed. Open it again before you save.");
    }

    /**
     * The ID is the server's, so a new record never has the ID of a deleted one.
     *
     * @param workspace where the person chose the competency, or null on the page of the account
     */
    public ProfileDTO saveNewGoal(@Nullable Long workspace, AddLearningGoalDTO value) {
        var competency = competency(workspace, value.competency());
        var chosen = chosen(workspace, competency);
        long account = lockOwn();
        var words = given(value.words());
        var id = competency == null ? null : competency.id();
        requireGoal(words, id);
        boolean there = goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .anyMatch(goal -> goal.getState() == LearningGoal.State.ACTIVE
                        && Objects.equals(goal.getWords(), words)
                        && Objects.equals(goal.getCompetencyId(), id)
                        // The same words in a goal of another workspace do not show here.
                        && (workspace == null ? goal.getWorkspaceId() == null : isIn(workspace, goal)));
        if (!there) {
            if (competency != null && competency.state() != LearningState.ACTIVE) throw notInUse();
            requireOneActive(account, null, id, LearningGoal.State.ACTIVE);
            goals.saveAndFlush(newGoal(
                    UUID.randomUUID(),
                    account,
                    LearningGoal.StartedBy.PERSON,
                    words,
                    chosen,
                    LearningGoal.State.ACTIVE));
        }
        return view(account);
    }

    /** A field that the change leaves out stays. An empty one is removed. */
    public ProfileDTO saveGoal(@Nullable Long workspace, UUID id, SaveLearningGoalDTO value) {
        var competency = competency(workspace, value.competency());
        long account = lockOwn();
        var goal = goals.findByIdAndAccountId(id, account)
                .filter(one -> workspace == null || isIn(workspace, one))
                .orElseThrow(Profiles::changed);
        if (goal.getRevision() != value.revision()) throw changed();
        var words = value.words() == null ? goal.getWords() : given(value.words());
        var chosen = goal.getCompetency();
        // The same competency again is no new choice, so its name stays.
        if (competency != null && (chosen == null || chosen.competencyId() != competency.id())) {
            if (competency.state() != LearningState.ACTIVE) throw notInUse();
            chosen = chosen(workspace, competency);
        } else if (competency == null && value.competency() != null) chosen = null;
        var named = chosen == null ? null : chosen.competencyId();
        // The checks read the goals, and that writes a changed one. So nothing changes before them.
        requireGoal(words, named);
        requireOneActive(account, id, named, value.state());
        goal.change(words, chosen, value.state());
        goals.saveAndFlush(goal);
        return view(account);
    }

    private static @Nullable String given(@Nullable String text) {
        return text == null || text.isBlank() ? null : text;
    }

    /** Holds the competency before the account, in the order in which its deletion reaches the goals. */
    private LearningEntries.@Nullable Entry competency(@Nullable Long workspace, @Nullable String key) {
        var wanted = given(key);
        if (wanted == null) return null;
        if (workspace == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose the competency in its workspace.");
        owners.ofWorkspaceJob(workspace);
        return learning.holdCompetency(workspace, wanted).orElseThrow(Profiles::notInUse);
    }

    private static LearningGoal.@Nullable Chosen chosen(
            @Nullable Long workspace, LearningEntries.@Nullable Entry competency) {
        return workspace == null || competency == null
                ? null
                : new LearningGoal.Chosen(workspace, competency.id(), competency.name());
    }

    private static ResponseStatusException notInUse() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This workspace has no such competency in use.");
    }

    private static void requireGoal(@Nullable String words, @Nullable Long competency) {
        if (words == null && competency == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Write a goal, or choose a competency.");
    }

    private void requireOneActive(
            long account, @Nullable UUID goal, @Nullable Long competency, LearningGoal.State state) {
        if (competency == null || state != LearningGoal.State.ACTIVE) return;
        if (goals.findByAccountIdOrderByCreatedAtAscIdAsc(account).stream()
                .anyMatch(one -> one.getState() == LearningGoal.State.ACTIVE
                        && competency.equals(one.getCompetencyId())
                        && !one.getId().equals(goal)))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "You already work on this competency. Change that goal instead.");
    }

    private LearningGoal newGoal(
            UUID id,
            long account,
            LearningGoal.StartedBy startedBy,
            @Nullable String words,
            LearningGoal.@Nullable Chosen competency,
            LearningGoal.State state) {
        return new LearningGoal(
                id,
                account,
                startedBy,
                words,
                competency,
                state,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    public ProfileDTO removeGoal(UUID id, long revision) {
        long account = lockOwn();
        goals.findByIdAndAccountId(id, account)
                .ifPresentOrElse(
                        goal -> {
                            if (goal.getRevision() != revision) throw changed();
                            goals.delete(goal);
                            goals.flush();
                            removed.record(id);
                        },
                        () -> removed.confirm(id));
        audit.requestedByOwner(account);
        return view(account);
    }

    public ProfileDTO savePreference(SaveFeedbackPreferenceDTO value) {
        long account = lockOwn();
        put(UUID.randomUUID(), account, value.onKind(), value.onId(), value.words());
        return view(account);
    }

    private Optional<FeedbackPreference> preference(long account, @Nullable String kind, @Nullable String target) {
        return preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> Objects.equals(one.getOnKind(), kind) && Objects.equals(one.getOnId(), target))
                .findFirst();
    }

    /** One preference for one target. The ID is for a new one. */
    private void put(UUID id, long account, @Nullable String kind, @Nullable String target, String words) {
        requireTarget(kind, target);
        var one = preference(account, kind, target)
                .orElseGet(() -> new FeedbackPreference(id, account, kind, target, words));
        one.change(words);
        preferences.saveAndFlush(one);
    }

    private static void requireTarget(@Nullable String kind, @Nullable String target) {
        if ((kind == null) != (target == null)
                || (kind != null && kind.isBlank())
                || (target != null && target.isBlank())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    public ProfileDTO removePreference(UUID id) {
        long account = lockOwn();
        preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> one.getId().equals(id))
                .findFirst()
                .ifPresentOrElse(this::delete, () -> removed.confirm(id));
        audit.requestedByOwner(account);
        return view(account);
    }

    private void delete(FeedbackPreference one) {
        preferences.delete(one);
        preferences.flush();
        removed.record(one.getId(), one.getJoinedIds());
    }

    public ProfileDTO saveNewNote(AddOwnNoteDTO value) {
        long account = lockOwn();
        var note = notes.findByAccountId(account).orElse(null);
        if (note == null) notes.saveAndFlush(new OwnNote(UUID.randomUUID(), account, value.text()));
        else if (!note.getText().equals(value.text())) throw changed();
        return view(account);
    }

    public ProfileDTO saveNote(UUID id, SaveOwnNoteDTO value) {
        long account = lockOwn();
        var note = note(account, id).orElseThrow(Profiles::changed);
        if (note.getRevision() != value.revision()) throw changed();
        note.change(value.text());
        notes.saveAndFlush(note);
        return view(account);
    }

    private Optional<OwnNote> note(long account, UUID id) {
        return notes.findByAccountId(account).filter(note -> note.getId().equals(id));
    }

    public ProfileDTO removeNote(UUID id, long revision) {
        long account = lockOwn();
        note(account, id)
                .ifPresentOrElse(
                        note -> {
                            if (note.getRevision() != revision) throw changed();
                            notes.delete(note);
                            notes.flush();
                            removed.record(id, note.getJoinedIds());
                        },
                        () -> removed.confirm(id));
        audit.requestedByOwner(account);
        return view(account);
    }

    /** The ID of what Hephaestus makes comes from its call, so a repeated call never makes it twice. */
    private static UUID madeBy(long account, String key) {
        return UUID.nameUUIDFromBytes((account + "/" + key).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A goal that Hephaestus writes after the person asked for it or agreed. Without an ID it starts a new goal. A goal
     * that the person removed stays removed, so the call can change nothing. Nor does it change a goal that
     * {@link #forSession} does not show in this workspace.
     */
    public void saveGoalFromSession(
            long workspace, long account, @Nullable UUID id, String key, String words, String stateName) {
        var state = LearningGoal.State.valueOf(stateName.toUpperCase(Locale.ROOT));
        owners.ofJob(account);
        lock(account);
        if (id == null) {
            var made = madeBy(account, key);
            if (goals.findByIdAndAccountId(made, account).isPresent() || removed.contains(made)) return;
            goals.saveAndFlush(newGoal(made, account, LearningGoal.StartedBy.HEPHAESTUS, words, null, state));
            return;
        }
        goals.findByIdAndAccountId(id, account)
                .filter(goal -> isIn(workspace, goal))
                .ifPresent(goal -> {
                    // A session does not know competencies. It changes the words and the state, and the competency
                    // stays.
                    requireOneActive(account, id, goal.getCompetencyId(), state);
                    goal.change(words, goal.getCompetency(), state);
                    goals.saveAndFlush(goal);
                });
    }

    public void savePreferenceFromSession(
            long account, @Nullable String kind, @Nullable String target, String key, String words) {
        owners.ofJob(account);
        lock(account);
        var made = madeBy(account, key);
        if (!removed.contains(made)) put(made, account, kind, target, words);
    }

    public void removePreferenceFromSession(long account, @Nullable String kind, @Nullable String target) {
        owners.ofJob(account);
        lock(account);
        preference(account, kind, target).ifPresent(this::delete);
    }

    /** The profile as one section of the person's export. */
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        owners.ofJob(accountId);
        var current = view(accountId);
        return List.of(new Section(
                PortableField.PROFILE, current.isEmpty() ? mapper.nullNode() : mapper.valueToTree(current)));
    }
}
