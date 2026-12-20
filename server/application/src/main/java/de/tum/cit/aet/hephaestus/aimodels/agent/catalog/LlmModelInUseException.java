package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.CONFLICT)
public class LlmModelInUseException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private LlmModelInUseException(String message) {
        super(message);
    }

    /** A model of the instance, which a workspace can assign and the personal settings can choose. */
    public static LlmModelInUseException ofInstance(Long modelId) {
        return new LlmModelInUseException("You cannot delete LLM model " + modelId
                + " because a workspace still assigns it, or Questions outside a workspace still uses it.");
    }

    /** A workspace's own model, which only that workspace can assign. */
    public static LlmModelInUseException ofWorkspace(Long modelId) {
        return new LlmModelInUseException(
                "You cannot delete LLM model " + modelId + " because this workspace still assigns it.");
    }
}
