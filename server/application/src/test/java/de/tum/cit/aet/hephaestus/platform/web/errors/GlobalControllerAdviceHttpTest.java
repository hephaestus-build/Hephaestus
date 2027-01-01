package de.tum.cit.aet.hephaestus.platform.web.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceControllerAdvice;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationAdvices;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Tag("unit")
class GlobalControllerAdviceHttpTest {
    @Test
    void shouldWriteValidationErrorsAsTopLevelProblemExtensions() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new RefusingController())
                .setControllerAdvice(new GlobalControllerAdvice())
                .build();

        mvc.perform(post("/validated").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.value[0]").exists())
                .andExpect(jsonPath("$.properties").doesNotExist());
    }

    record ValidationInputDTO(@NotBlank String value) {}

    @ParameterizedTest
    @ValueSource(strings = {"optimistic", "pessimistic"})
    void shouldReturnARetryableConflictWithoutDatabaseDetailsWhenAConcurrentWriteWins(String kind) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new RefusingController())
                .setControllerAdvice(new GlobalControllerAdvice())
                .build();

        mvc.perform(get("/concurrent/{kind}", kind))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.title").value("Concurrent change"))
                .andExpect(jsonPath("$.detail").value("Another request is changing this data. Reload and try again."));
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404, 409, 429})
    void shouldPreserveProblemAndHeadersWhenFrameworkErrorIsThrown(int statusCode) throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new RefusingController())
                .setControllerAdvice(new GlobalControllerAdvice())
                .build();
        var response = mvc.perform(get("/refused/{status}", statusCode))
                .andExpect(status().is(statusCode))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(statusCode))
                .andExpect(jsonPath("$.detail").value("This review action is not available."))
                .andExpect(jsonPath("$.reason").value("ACTION_REFUSED"));
        if (statusCode == 429) response.andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"));
    }

    /**
     * The workspace advice runs first for every controller, so both advices take part: a handler for a generic type
     * there would take each {@link InvalidInputException} before the global advice could return its message.
     */
    @Test
    void shouldReturnTheMessageOfAnInvalidInputButNotOfAGenericArgumentError() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new RefusingController())
                .setControllerAdvice(new WorkspaceControllerAdvice(), new GlobalControllerAdvice())
                .build();

        mvc.perform(get("/input"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid request"))
                .andExpect(jsonPath("$.detail").value("Choose a supported item kind."));
        mvc.perform(get("/argument"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("We could not accept this request. Check it and try again."))
                .andExpect(content().string(not(containsString("internal.example"))));
    }

    /** With every advice of the application: a failed state check is the server's fault, not a conflict of the sender. */
    @Test
    void shouldAnswerAFailedStateCheckAsAServerErrorWithoutItsMessage() throws Exception {
        ApplicationAdvices.mvc(null, new RefusingController())
                .perform(get("/state"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.title").value("Workspace operation failed"))
                .andExpect(content().string(not(containsString("internal.example"))));
    }

    @Test
    void shouldReturnTheIdentityConflictWhenAnAccountIsBeingErased() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new RefusingController())
                .setControllerAdvice(new WorkspaceControllerAdvice(), new GlobalControllerAdvice())
                .build();

        mvc.perform(get("/identity"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Identity unavailable"))
                .andExpect(jsonPath("$.detail").value("This account is being erased."));
    }

    /** With every advice of the application: a service refuses with the parent type, method security with the other. */
    @ParameterizedTest
    @ValueSource(strings = {"service", "method"})
    void shouldAnswerEachDeniedAccessWithTheSameProblemAndNoErrorLog(String refusedBy) throws Exception {
        var logger = (Logger) LoggerFactory.getLogger(GlobalControllerAdvice.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            ApplicationAdvices.mvc(null, new RefusingController())
                    .perform(get("/denied/{refusedBy}", refusedBy))
                    .andExpect(status().isForbidden())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(403))
                    .andExpect(jsonPath("$.title").value("Access denied"))
                    .andExpect(jsonPath("$.detail").value("You do not have permission to do this."));
        } finally {
            logger.detachAppender(events);
        }
        assertThat(events.list).extracting(ILoggingEvent::getLevel).doesNotContain(Level.ERROR);
    }

    @RestController
    static class RefusingController {
        @GetMapping("/denied/{refusedBy}")
        void denied(@PathVariable String refusedBy) {
            if (refusedBy.equals("method"))
                throw new AuthorizationDeniedException("Access Denied", new AuthorizationDecision(false));
            throw new AccessDeniedException("The acting account is no longer active");
        }

        @GetMapping("/identity")
        long identity() {
            return new HumanAccount.Refused(HumanAccount.Refusal.OWNER_ERASED, 42L).requireAccountId();
        }

        @GetMapping("/input")
        void input() {
            throw new InvalidInputException("Choose a supported item kind.");
        }

        @GetMapping("/argument")
        void argument() {
            throw new IllegalArgumentException("https://internal.example/x id=42");
        }

        @GetMapping("/state")
        void state() {
            throw new IllegalStateException("https://internal.example/x id=42");
        }

        @PostMapping("/validated")
        ValidationInputDTO validate(@Valid @RequestBody ValidationInputDTO input) {
            return input;
        }

        @GetMapping("/concurrent/{kind}")
        void concurrent(@PathVariable String kind) {
            if (kind.equals("optimistic")) {
                throw new OptimisticLockingFailureException("private-row private-statement");
            }
            throw new PessimisticLockingFailureException("private-row private-statement");
        }

        @GetMapping("/refused/{status}")
        void refuse(@PathVariable int status) {
            var body = ProblemDetail.forStatusAndDetail(
                    HttpStatus.valueOf(status), "This review action is not available.");
            body.setProperty("reason", "ACTION_REFUSED");
            var exception = new ErrorResponseException(HttpStatus.valueOf(status), body, null);
            if (status == 429) exception.getHeaders().set(HttpHeaders.RETRY_AFTER, "60");
            throw exception;
        }
    }
}
