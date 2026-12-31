package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileChanges.SaveOwnNoteDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@RequestMapping("/user/mentor-profile")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The authenticated account owns the profile")
public class MentorProfileController {
    private final MentorProfiles profiles;

    @GetMapping
    @Operation(summary = "Read your profile", operationId = "getMentorProfile")
    public MentorProfileDTO read() {
        return profiles.read();
    }

    @PostMapping("/goals")
    @Operation(
            summary = "Add a learning goal",
            description = "The same words again add no second active goal.",
            operationId = "addLearningGoal")
    public MentorProfileDTO addGoal(@Valid @RequestBody AddLearningGoalDTO goal) {
        return profiles.saveNewGoal(goal);
    }

    @PutMapping("/goals/{id}")
    @Operation(summary = "Save a learning goal", operationId = "saveLearningGoal")
    public MentorProfileDTO saveGoal(@PathVariable UUID id, @Valid @RequestBody SaveLearningGoalDTO goal) {
        return profiles.saveGoal(id, goal);
    }

    @DeleteMapping("/goals/{id}")
    @Operation(summary = "Remove a learning goal", operationId = "removeLearningGoal")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public MentorProfileDTO removeGoal(@PathVariable UUID id, @RequestParam long revision) {
        return profiles.removeGoal(id, revision);
    }

    @PutMapping("/preferences")
    @Operation(
            summary = "Save how you want feedback",
            description = "There is one preference for each practice or place, and one that always applies.",
            operationId = "saveFeedbackPreference")
    public MentorProfileDTO savePreference(@Valid @RequestBody SaveFeedbackPreferenceDTO preference) {
        return profiles.savePreference(preference);
    }

    @DeleteMapping("/preferences/{id}")
    @Operation(summary = "Remove a feedback preference", operationId = "removeFeedbackPreference")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public MentorProfileDTO removePreference(@PathVariable UUID id) {
        return profiles.removePreference(id);
    }

    @PostMapping("/notes")
    @Operation(
            summary = "Write about yourself",
            description = "You have one note. The same text again changes nothing.",
            operationId = "addOwnNote")
    public MentorProfileDTO addNote(@Valid @RequestBody AddOwnNoteDTO note) {
        return profiles.saveNewNote(note);
    }

    @PutMapping("/notes/{id}")
    @Operation(summary = "Save what you wrote about yourself", operationId = "saveOwnNote")
    public MentorProfileDTO saveNote(@PathVariable UUID id, @Valid @RequestBody SaveOwnNoteDTO note) {
        return profiles.saveNote(id, note);
    }

    @DeleteMapping("/notes/{id}")
    @Operation(summary = "Remove what you wrote about yourself", operationId = "removeOwnNote")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public MentorProfileDTO removeNote(@PathVariable UUID id, @RequestParam long revision) {
        return profiles.removeNote(id, revision);
    }
}
