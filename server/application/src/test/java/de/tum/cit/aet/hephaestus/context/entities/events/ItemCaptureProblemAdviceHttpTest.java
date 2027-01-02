package de.tum.cit.aet.hephaestus.context.entities.events;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.platform.web.errors.GlobalControllerAdvice;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * A request whose work Hephaestus cannot read, answered through the MVC stack with both advices in place: the capture
 * advice answers before the catch-all of {@code GlobalControllerAdvice}, and a 503 names no time to wait.
 */
@Tag("unit")
class ItemCaptureProblemAdviceHttpTest extends BaseUnitTest {
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new CapturingController())
            .setControllerAdvice(new ItemCaptureProblemAdvice(new SimpleMeterRegistry()), new GlobalControllerAdvice())
            .build();

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"SOURCE_NOT_READY", "CAPTURE_FAILED", "CHECKOUT_UNVERIFIED"})
    void shouldAnswer503WithNoRetryAfterBecauseNoTimeIsKnown(ItemCaptureCode code) throws Exception {
        var label = MentoringCopy.code("work-unreadable.", code);
        mvc.perform(get("/capture/{code}", code.name()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type")
                        .value(ProblemType.WORK_UNREADABLE.uri().toString()))
                .andExpect(jsonPath("$.label.code").value(label))
                .andExpect(jsonPath("$.detail").value(MentoringCopy.text(label)));
    }

    /** An invalid record that Hephaestus stored itself is the server's fault: the answer says that no attempt helps. */
    @Test
    void shouldAnswerAnInvalidStoredRecordWith500ThatSaysNoAttemptHelps() throws Exception {
        var label = MentoringCopy.code("work-unreadable.", ItemCaptureCode.STORED_RECORD_INVALID);
        mvc.perform(get("/capture/{code}", ItemCaptureCode.STORED_RECORD_INVALID.name()))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.type")
                        .value(ProblemType.WORK_UNREADABLE.uri().toString()))
                .andExpect(jsonPath("$.label.code").value(label))
                .andExpect(
                        jsonPath("$.detail")
                                .value(
                                        "Hephaestus cannot read this work, because its saved record of the work is not valid. Another attempt does not help."));
    }

    @ParameterizedTest
    @EnumSource(
            value = ItemCaptureCode.class,
            names = {"SOURCE_NOT_READY", "CAPTURE_FAILED", "CHECKOUT_UNVERIFIED", "STORED_RECORD_INVALID"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldAnswerEveryOtherCodeWith422AndNoRetryAfter(ItemCaptureCode code) throws Exception {
        mvc.perform(get("/capture/{code}", code.name()))
                .andExpect(status().is(422))
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.type")
                        .value(ProblemType.WORK_UNREADABLE.uri().toString()));
    }

    @RestController
    static class CapturingController {
        @GetMapping("/capture/{code}")
        String capture(@PathVariable ItemCaptureCode code) {
            throw new ItemCaptureException(code, "internal: repository 42 of installation 7");
        }
    }
}
