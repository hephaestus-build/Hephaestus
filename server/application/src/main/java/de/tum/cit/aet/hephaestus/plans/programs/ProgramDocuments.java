package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.StorableText;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The stored form of a {@link ProgramDocument}. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ProgramDocuments {
    /** A program without problems needs far less. A draft can be longer, because it is saved before it is checked. */
    private static final int LONGEST_DRAFT = 100_000;

    private static final int LONGEST_NUMBER = 20;

    /** The fields that hold what somebody wrote. Every other field is a key, a date or a number. */
    private static final Set<String> WORDS = Set.of("name", "purpose", "help");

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

    /** The same program with each of its texts replaced by what {@code redact} leaves of it. */
    JsonNode erase(JsonNode stored, UnaryOperator<String> redact) {
        var rest = stored.deepCopy();
        texts(rest)
                .forEach(text -> text.place()
                        .put(
                                text.field(),
                                redact.apply(text.place().get(text.field()).stringValue())));
        return rest;
    }

    boolean mentions(JsonNode stored, List<String> names) {
        return texts(stored).stream()
                .map(text -> text.place().get(text.field()).stringValue())
                .anyMatch(text -> names.stream().filter(name -> !name.isBlank()).anyMatch(text::contains));
    }

    private record Text(ObjectNode place, String field) {}

    private static List<Text> texts(JsonNode node) {
        var texts = new ArrayList<Text>();
        if (node instanceof ObjectNode place) {
            for (String field : WORDS) {
                if (place.path(field).isString()) texts.add(new Text(place, field));
            }
        }
        for (JsonNode child : node) texts.addAll(texts(child));
        return texts;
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
