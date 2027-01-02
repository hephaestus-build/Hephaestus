package de.tum.cit.aet.hephaestus.plans.programs;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a program says. Every way in reads and checks this one document ({@link ProgramValidation}).
 *
 * <p>The people of a program are stored beside it. Its texts can still mention somebody: an erasure replaces such words
 * in the draft and in every version ({@link ProgramText}).
 *
 * <p>The keys of steps and moments stay the same from version to version. A person's own changes and the stored
 * moments point at them.
 */
@Schema(
        name = "ProgramDocument",
        description = "What a program says. A draft can leave out each field. A published version has no problems")
public record ProgramDocument(
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotBlank(message = "Give the program a name.")
        @Size(max = 120, message = "Use at most 120 characters for the name.")
        String name,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotBlank(message = "Say what people work toward.")
        @Size(max = 2000, message = "Use at most 2,000 characters for what people work toward.")
        String purpose,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "2027-01-04")
        @NotNull(message = "Say when the program starts.")
        LocalDate startsOn,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "2027-02-14")
        @NotNull(message = "Say when the program ends.")
        LocalDate endsOn,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "Europe/Berlin")
        @NotNull(message = "Choose a time zone.")
        ZoneId timeZone,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotNull(message = "Add at least one step.")
        @Size(min = 1, max = 30, message = "Use 1 to 30 steps.")
        List<@NotNull(message = "This step is empty.") @Valid Step> steps,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotNull(message = "List the moments, or give an empty list.")
        @Size(max = 20, message = "Use at most 20 moments.")
        List<@NotNull(message = "This moment is empty.") @Valid Moment> moments)
        implements KnownFieldsOnly {

    static final String KEY = "[a-z0-9]+(-[a-z0-9]+)*";
    static final String KEY_MESSAGE = "Use lowercase letters, digits and single hyphens for the key.";
    /** Days are decimals here, so that the check can refuse half a day. As an integer, 0.5 would be read as 0. */
    public static final String WHOLE_DAYS = "Use a whole number of days.";

    /**
     * Something to reach, on a due date or some days after the program begins for a person. Its key keeps its meaning: a
     * published name never changes under it ({@link ProgramValidation}).
     *
     * @param dueAfterDays days after the latest of the start of the program, joining the workspace and being added
     */
    @Schema(name = "ProgramStep")
    public record Step(
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotNull(message = "Give the step a key.")
            @Size(max = 64, message = "Use at most 64 characters for the key.")
            @Pattern(regexp = KEY, message = KEY_MESSAGE)
            String key,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotBlank(message = "Give the step a name.")
            @Size(max = 120, message = "Use at most 120 characters for the name.")
            String name,

            @Schema(implementation = String.class, example = "2027-01-15") @Nullable
            LocalDate dueOn,

            @Schema(
                    description =
                            "Days after the program starts, after you join or after you are added: the latest counts")
            @Min(value = 0, message = "Use 0 or more days.")
            @Max(value = 730, message = "Use at most 730 days.")
            @Digits(integer = Integer.MAX_VALUE, fraction = 0, message = WHOLE_DAYS)
            @Nullable
            BigDecimal dueAfterDays)
            implements KnownFieldsOnly {}

    /** A good time to help. The stored JSON holds the type names. */
    // The mapping names the values that Jackson writes: without it OpenAPI takes the schema names as the values.
    @Schema(
            name = "ProgramMoment",
            discriminatorProperty = "type",
            discriminatorMapping = {
                @DiscriminatorMapping(value = "AROUND_STEP", schema = AroundStep.class),
                @DiscriminatorMapping(value = "WEEKLY", schema = Weekly.class),
            })
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = AroundStep.class, name = "AROUND_STEP"),
        @JsonSubTypes.Type(value = Weekly.class, name = "WEEKLY"),
    })
    sealed interface Moment extends KnownFieldsOnly {
        String key();

        LocalTime time();

        String help();
    }

    /** @param days days from the step: -3 is three days before it, 1 is the day after it */
    @Schema(name = "AroundStepProgramMoment")
    record AroundStep(
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotNull(message = "Give the moment a key.")
            @Size(max = 64, message = "Use at most 64 characters for the key.")
            @Pattern(regexp = KEY, message = KEY_MESSAGE)
            String key,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "The key of the step")
            @NotNull(message = "Choose the step.")
            String step,

            @Schema(
                    requiredMode = RequiredMode.NOT_REQUIRED,
                    description = "Days from the step. A negative number is before it")
            @Min(value = -60, message = "Use at most 60 days before the step.")
            @Max(value = 60, message = "Use at most 60 days after the step.")
            @NotNull(message = "Say how many days before or after the step.")
            @Digits(integer = Integer.MAX_VALUE, fraction = 0, message = WHOLE_DAYS)
            BigDecimal days,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "09:00")
            @NotNull(message = "Choose a time.")
            LocalTime time,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotBlank(message = "Say what Hephaestus should help with.")
            @Size(max = 500, message = "Use at most 500 characters for the help.")
            String help)
            implements Moment {}

    @Schema(name = "WeeklyProgramMoment")
    record Weekly(
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotNull(message = "Give the moment a key.")
            @Size(max = 64, message = "Use at most 64 characters for the key.")
            @Pattern(regexp = KEY, message = KEY_MESSAGE)
            String key,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED) @NotNull(message = "Choose a day of the week.")
            DayOfWeek day,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "09:00")
            @NotNull(message = "Choose a time.")
            LocalTime time,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotBlank(message = "Say what Hephaestus should help with.")
            @Size(max = 500, message = "Use at most 500 characters for the help.")
            String help)
            implements Moment {}
}
