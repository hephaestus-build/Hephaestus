package de.tum.cit.aet.hephaestus.profile;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveOwnNoteDTO;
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
@RequestMapping("/user/profile")
@Tag(name = "Account")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The authenticated account owns the profile")
public class ProfileController {
    private final Profiles profiles;

    @GetMapping
    @Operation(summary = "Read your profile", operationId = "getProfile")
    public ProfileDTO read() {
        return profiles.read();
    }

    @PostMapping("/goals")
    @Operation(
            summary = "Add a learning goal",
            description =
                    "The same words again add no second active goal. A goal with an outcome starts in its workspace.",
            operationId = "addLearningGoal")
    public ProfileDTO addGoal(@Valid @RequestBody AddLearningGoalDTO goal) {
        return profiles.saveNewGoal(null, goal);
    }

    @PutMapping("/goals/{id}")
    @Operation(summary = "Save a learning goal", operationId = "saveLearningGoal")
    public ProfileDTO saveGoal(@PathVariable UUID id, @Valid @RequestBody SaveLearningGoalDTO goal) {
        return profiles.saveGoal(null, id, goal);
    }

    @PostMapping("/goals/{id}/keep-own")
    @Operation(
            summary = "Keep a goal of a workspace as your own",
            description = "From now on every workspace shows the goal to you, and your Mentor reads it there. It works"
                    + " when the goal names no outcome, also after its workspace was deleted. The same request"
                    + " again changes nothing.",
            operationId = "keepLearningGoalAsOwn")
    public ProfileDTO keepGoalAsOwn(@PathVariable UUID id, @RequestParam long revision) {
        return profiles.keepGoalAsOwn(id, revision);
    }

    @DeleteMapping("/goals/{id}")
    @Operation(summary = "Remove a learning goal", operationId = "removeLearningGoal")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public ProfileDTO removeGoal(@PathVariable UUID id, @RequestParam long revision) {
        return profiles.removeGoal(id, revision);
    }

    @PutMapping("/preferences")
    @Operation(
            summary = "Save how you want feedback",
            description = "There is one preference for each practice or place, and one that always applies.",
            operationId = "saveFeedbackPreference")
    public ProfileDTO savePreference(@Valid @RequestBody SaveFeedbackPreferenceDTO preference) {
        return profiles.savePreference(preference);
    }

    @DeleteMapping("/preferences/{id}")
    @Operation(summary = "Remove a feedback preference", operationId = "removeFeedbackPreference")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public ProfileDTO removePreference(@PathVariable UUID id) {
        return profiles.removePreference(id);
    }

    @PostMapping("/notes")
    @Operation(
            summary = "Write about yourself",
            description = "You have one note. The same text again changes nothing.",
            operationId = "addOwnNote")
    public ProfileDTO addNote(@Valid @RequestBody AddOwnNoteDTO note) {
        return profiles.saveNewNote(note);
    }

    @PutMapping("/notes/{id}")
    @Operation(summary = "Save what you wrote about yourself", operationId = "saveOwnNote")
    public ProfileDTO saveNote(@PathVariable UUID id, @Valid @RequestBody SaveOwnNoteDTO note) {
        return profiles.saveNote(id, note);
    }

    @DeleteMapping("/notes/{id}")
    @Operation(summary = "Remove what you wrote about yourself", operationId = "removeOwnNote")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public ProfileDTO removeNote(@PathVariable UUID id, @RequestParam long revision) {
        return profiles.removeNote(id, revision);
    }
}
