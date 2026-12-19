package de.tum.cit.aet.hephaestus.agentruns.catalog;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "catalog", propagate = false)
public class LlmModelUnavailableException extends IllegalStateException {
    @Serial
    private static final long serialVersionUID = 1L;

    public LlmModelUnavailableException(String message) {
        super(message);
    }
}
