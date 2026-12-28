package de.tum.cit.aet.hephaestus.mentor.plan;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch.Destination;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch.Response;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch.View;
import de.tum.cit.aet.hephaestus.mentor.plan.HomeReads.HomeFeedbackListDTO;
import de.tum.cit.aet.hephaestus.mentor.plan.HomeReads.HomePlansDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnServerRole
@RequestMapping("/user/home")
@Tag(name = "Home", description = "Your feedback and plans across your workspaces")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class HomeController {

    private final HomeReads home;

    @GetMapping("/feedback")
    @Operation(operationId = "listMyHomeFeedback", summary = "Read your feedback across your workspaces")
    public HomeFeedbackListDTO feedback(
            @RequestParam(required = false) @Size(max = 160) @Nullable String cursor,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) @Nullable View view,
            @RequestParam(required = false) @Size(max = 255) @Nullable String workspace,
            @RequestParam(required = false) @Size(max = 255) @Nullable String practice,
            @RequestParam(required = false) @Nullable Instant preparedSince,
            @RequestParam(required = false) @Pattern(regexp = "^[1-9][0-9]{0,18}$") @Nullable String work,
            @RequestParam(required = false) @Nullable Destination destination,
            @RequestParam(required = false) @Nullable Response response,
            @RequestParam(required = false) @Nullable Instant respondedSince,
            @RequestParam(required = false) @Nullable UUID selected) {
        return home.feedback(
                PersonAct.fromPrincipal().requireSelf(),
                cursor,
                size,
                new HomeFeedbackSearch(
                        view,
                        workspace,
                        practice,
                        preparedSince,
                        work,
                        destination,
                        response,
                        respondedSince,
                        selected));
    }

    @GetMapping("/plans")
    @Operation(operationId = "listMyHomePlans", summary = "Read your plans across your workspaces")
    public HomePlansDTO plans() {
        return home.plans(PersonAct.fromPrincipal().requireSelf());
    }

    public record HomeActivityDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean hasNew,

            @NonNull List<HomeReads.HomeWorkspaceDTO> unavailable) {}

    @GetMapping("/activity")
    @Operation(operationId = "getMyHomeActivity", summary = "Check whether Home has something new")
    public HomeActivityDTO activity() {
        var activity = home.activity(PersonAct.fromPrincipal().requireSelf());
        return new HomeActivityDTO(activity.hasNew(), activity.unavailable());
    }
}
