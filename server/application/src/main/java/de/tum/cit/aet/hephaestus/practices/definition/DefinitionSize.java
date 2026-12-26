package de.tum.cit.aet.hephaestus.practices.definition;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.json.JsonMapper;

public final class DefinitionSize {
    public static final int MAX_BYTES = 1024 * 1024;

    private DefinitionSize() {}

    public static void check(JsonMapper mapper, PracticeDefinition definition) {
        int bytes = mapper.writeValueAsString(definition).getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_BYTES)
            throw new InvalidInputException("The practice definition takes " + bytes + " bytes. Shorten it to "
                    + MAX_BYTES + " bytes or fewer.");
    }
}
