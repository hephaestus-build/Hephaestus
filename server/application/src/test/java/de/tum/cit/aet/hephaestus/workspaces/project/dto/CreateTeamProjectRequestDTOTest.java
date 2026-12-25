package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** What the name of a team project may be. The route of {@code TeamProjectController} refuses what this refuses. */
class CreateTeamProjectRequestDTOTest extends BaseUnitTest {
    private static ValidatorFactory validation;
    private static Validator validator;

    @BeforeAll
    static void open() {
        validation = Validation.buildDefaultValidatorFactory();
        validator = validation.getValidator();
    }

    @AfterAll
    static void close() {
        validation.close();
    }

    @ParameterizedTest
    @MethodSource("acceptedNames")
    void shouldTakeANameWithoutTheSpacesAroundIt(String sent, String stored) {
        var request = new CreateTeamProjectRequestDTO(sent, UUID.randomUUID());

        assertThat(request.name()).isEqualTo(stored);
        assertThat(validator.validate(request)).isEmpty();
    }

    static Stream<Arguments> acceptedNames() {
        String longest = "😀".repeat(100);
        return Stream.of(
                Arguments.of("C", "C"),
                Arguments.of(longest, longest),
                // Spaces around the name go, also the ones that String.strip keeps.
                Arguments.of("   Cup return  \n", "Cup return"),
                // A format character beside visible ones belongs to the name, as in a joined emoji.
                Arguments.of("👩‍🔧 repairs", "👩‍🔧 repairs"));
    }

    @ParameterizedTest
    @MethodSource("refusedNames")
    void shouldRefuseANameThatIsTooLongOrThatPeopleCannotRead(@Nullable String name) {
        var body = JsonMapper.shared().createObjectNode();
        body.put("requestKey", UUID.randomUUID().toString());
        body.put("name", name);

        assertThat(refused(body.toString())).containsExactly("name");
    }

    static Stream<@Nullable String> refusedNames() {
        return Stream.of(
                null,
                "",
                "   ",
                "   ",
                "​⁠﻿",
                "c".repeat(101),
                "😀".repeat(101),
                "Cup\u0000s",
                "Cup\nreturn",
                "Cup\u007Fs",
                "Cup return",
                "Cups\u202E",
                "\u2066Cups\u2069",
                "Cu\u200Bps",
                "\u3164Cups",
                "\u2800");
    }

    @Test
    void shouldRefuseABodyWithoutANameOrAKey() {
        assertThat(refused("{\"requestKey\":\"" + UUID.randomUUID() + "\"}")).containsExactly("name");
        assertThat(refused("{\"name\":\"Cups\"}")).containsExactly("requestKey");
    }

    private static Stream<String> refused(String body) {
        var request = JsonMapper.shared().readValue(body, CreateTeamProjectRequestDTO.class);
        return validator.validate(request).stream()
                .map(violation -> violation.getPropertyPath().toString());
    }
}
