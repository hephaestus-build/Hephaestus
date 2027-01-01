package de.tum.cit.aet.hephaestus.platform.web.errors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.testconfig.ApplicationAdvices;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The cause of an exception stays on the server: the answer is the one that the exception gives without it. */
class WrappedExceptionAnswerTest extends BaseUnitTest {

    @RestController
    static class Failing {
        private final RuntimeException failure;

        Failing(RuntimeException failure) {
            this.failure = failure;
        }

        @GetMapping("/failing")
        void fail() {
            throw failure;
        }
    }

    private static MockHttpServletResponse answerTo(RuntimeException failure) throws Exception {
        return ApplicationAdvices.mvc(null, new Failing(failure))
                .perform(get("/failing"))
                .andReturn()
                .getResponse();
    }

    @Test
    void shouldAnswerAFailedPreconditionThatAMissingRowCaused() throws Exception {
        var answer = answerTo(new PreconditionFailedException(new EntityNotFoundException("Catalog practice", "gone")));

        assertThat(answer.getStatus()).isEqualTo(HttpStatus.PRECONDITION_FAILED.value());
        assertThat(answer.getContentAsString())
                .isEqualTo(answerTo(new PreconditionFailedException()).getContentAsString());
    }

    @Test
    void shouldKeepTheCauseOfAnUnexpectedFailureOnTheServer() throws Exception {
        var answer = answerTo(new RuntimeException("outer text", new InvalidInputException("inner text")));

        assertThat(answer.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
        assertThat(answer.getContentAsString())
                .doesNotContain("inner text")
                .isEqualTo(answerTo(new RuntimeException("outer text")).getContentAsString());
    }

    @Test
    void shouldMaskWorkThatCannotBeReadWhateverRefusedIt() throws Exception {
        var refused = new ResponseStatusException(HttpStatus.CONFLICT, "This person withdrew consent");

        var answer = answerTo(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "withheld", refused));

        assertThat(answer.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT.value());
        assertThat(answer.getContentAsString())
                .contains("work-unreadable.item-not-visible")
                .doesNotContain("withdrew")
                .isEqualTo(answerTo(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "withheld"))
                        .getContentAsString());
    }
}
