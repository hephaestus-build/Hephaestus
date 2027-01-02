package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.StorableText;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The stored form of a {@link ProgramDocument}. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ProgramDocuments {
    /** A program without problems needs far less. A draft can be longer, because it is saved before it is checked. */
    private static final int LONGEST_DRAFT = 100_000;

    private static final int LONGEST_NUMBER = 20;

    private final ObjectMapper mapper;

    ProgramDocument read(JsonNode stored) {
        return mapper.treeToValue(stored, ProgramDocument.class);
    }

    public ProgramDocument read(String stored) {
        return mapper.readValue(stored, ProgramDocument.class);
    }

    /** Takes a draft with problems. It refuses only what the database cannot hold or what no program needs. */
    JsonNode write(ProgramDocument program) {
        JsonNode json = mapper.valueToTree(program);
        if (!storable(json) || json.toString().length() > LONGEST_DRAFT) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "This draft is too long, or it has a character or a number that Hephaestus cannot save.");
        }
        return json;
    }

    private static boolean storable(JsonNode node) {
        if (node.isString()) return StorableText.isStorable(node.stringValue());
        if (node.isNumber()) {
            var number = node.decimalValue();
            return number.precision() <= LONGEST_NUMBER && Math.abs(number.scale()) <= LONGEST_NUMBER;
        }
        for (JsonNode child : node) {
            if (!storable(child)) return false;
        }
        return true;
    }
}
