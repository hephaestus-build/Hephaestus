package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditLedger;
import de.tum.cit.aet.hephaestus.accounts.audited.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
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
    public MentorProfileDTO getMentorProfile() {
        return profiles.read();
    }

    @PutMapping
    public MentorProfileDTO updateMentorProfile(@Valid @RequestBody MentorProfileDTO value) {
        return profiles.save(value);
    }

    @DeleteMapping
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    public MentorProfileDTO clearMentorProfile(@RequestParam String revision) {
        return profiles.clear(revision);
    }
}
