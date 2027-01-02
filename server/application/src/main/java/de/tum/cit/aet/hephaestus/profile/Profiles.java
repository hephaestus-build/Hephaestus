package de.tum.cit.aet.hephaestus.profile;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.FeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.OwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreference;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceOnItem;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceRepository;
import de.tum.cit.aet.hephaestus.profile.privacy.ProfileRemovalAdapter;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNote;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNoteRepository;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/** The profile of a person: how they want feedback, and their own note. Hephaestus reads it each time. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class Profiles {
    /** The shared session of an item reads the preferences of each person, so no person can fill it with their text. */
    static final int MAX_TEXT = 4000;

    private static final int MAX_TARGET = 255;

    private final FeedbackPreferenceRepository preferences;
    private final LearningEntries learning;
    private final OwnNoteRepository notes;
    private final OwnerScope owners;
    private final Removals removals;
    private final ProfileRemovalAdapter removed;
    private final PersonDataErasureAudit audit;

    @Transactional(readOnly = true)
    public ProfileDTO read() {
        return view(owners.fromPrincipal(PersonAct.fromPrincipal()));
    }

    /** What the personal session of this account reads. The session's door has checked that it is theirs. */
    @Transactional(readOnly = true)
    public ProfileDTO forSession(long account) {
        owners.ofJob(account);
        return view(account);
    }

    /**
     * How the person wants feedback on this item, for the shared session of the item. Never the rest of the profile. The
     * caller checks that the session writes to this person and that their AI choice allows the model.
     */
    @Transactional(readOnly = true)
    public List<FeedbackPreferenceOnItem> feedbackPreferencesOn(long account, long workspace, long item) {
        owners.ofJob(account);
        owners.keepWorkspaceJob(workspace);
        var found = preferences.findByAccountIdOrderById(account).stream()
                .filter(one -> one.getOnKind() == null || onPractice(one) || onItem(one, item))
                .toList();
        var keys = found.stream()
                .filter(Profiles::onPractice)
                .map(FeedbackPreference::getOnId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var names = learning.withKeys(workspace, keys).stream()
                .collect(Collectors.toMap(LearningEntries.Entry::key, LearningEntries.Entry::name));
        // A person can have a preference for a practice of another workspace. This one does not know it.
        return found.stream()
                .filter(one -> !onPractice(one) || names.containsKey(one.getOnId()))
                .map(one ->
                        new FeedbackPreferenceOnItem(onPractice(one) ? names.get(one.getOnId()) : null, one.getWords()))
                .toList();
    }

    private static boolean onPractice(FeedbackPreference one) {
        return "practice".equals(one.getOnKind());
    }

    private static boolean onItem(FeedbackPreference one, long item) {
        return "item".equals(one.getOnKind()) && Long.toString(item).equals(one.getOnId());
    }

    private ProfileDTO view(long account) {
        return new ProfileDTO(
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
     * database withdraws the ready exports at the commit, after the rows of the profile. A deletion of a workspace
     * takes them in this order too.
     */
    private void lock(long account) {
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        preferences.lockOwner(account);
    }

    private long lockOwn() {
        long account = owners.fromPrincipal(PersonAct.fromPrincipal());
        lock(account);
        return account;
    }

    public static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Your profile changed. Open it again before you save.");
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
        requireLength(words);
        var one = preference(account, kind, target)
                .orElseGet(() -> new FeedbackPreference(id, account, kind, target, words));
        one.change(words);
        preferences.saveAndFlush(one);
    }

    private static void requireTarget(@Nullable String kind, @Nullable String target) {
        if ((kind == null) != (target == null)
                || (kind != null && (kind.isBlank() || kind.length() > MAX_TARGET))
                || (target != null && (target.isBlank() || target.length() > MAX_TARGET)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }

    private static void requireLength(String text) {
        if (text.length() > MAX_TEXT)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Your text is longer than 4,000 characters. Shorten it and save again.");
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
        requireLength(value.text());
        long account = lockOwn();
        var note = notes.findByAccountId(account).orElse(null);
        if (note == null) notes.saveAndFlush(new OwnNote(UUID.randomUUID(), account, value.text()));
        else if (!note.getText().equals(value.text())) throw changed();
        return view(account);
    }

    public ProfileDTO saveNote(UUID id, SaveOwnNoteDTO value) {
        requireLength(value.text());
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
