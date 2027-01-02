package de.tum.cit.aet.hephaestus.plans.definitions;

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
 * What a Mentoring Plan says. Every way in reads and checks this one document ({@link PlanCheck}).
 *
 * <p>It names no person. A published version never changes, but the name of a person must be able to go. Thus, the
 * people of a plan are stored beside it.
 *
 * <p>The keys of milestones and moments stay the same from version to version. A person's own changes and the stored
 * moments point at them.
 */
@Schema(
        name = "MentoringPlanDocument",
        description =
                "What a Mentoring Plan says. A draft can leave out each field. A published version has no problems")
public record PlanDocument(
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotBlank(message = "Give the plan a name.")
        @Size(max = 120, message = "Use at most 120 characters for the name.")
        String name,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotBlank(message = "Say what people work toward.")
        @Size(max = 2000, message = "Use at most 2,000 characters for what people work toward.")
        String goal,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "2027-01-04")
        @NotNull(message = "Say when the plan starts.")
        LocalDate startsOn,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "2027-02-14")
        @NotNull(message = "Say when the plan ends.")
        LocalDate endsOn,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, implementation = String.class, example = "Europe/Berlin")
        @NotNull(message = "Choose a time zone.")
        ZoneId timeZone,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotNull(message = "Add at least one milestone.")
        @Size(min = 1, max = 30, message = "Use 1 to 30 milestones.")
        List<@NotNull(message = "This milestone is empty.") @Valid Milestone> milestones,

        @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
        @NotNull(message = "List the moments, or give an empty list.")
        @Size(max = 20, message = "Use at most 20 moments.")
        List<@NotNull(message = "This moment is empty.") @Valid Moment> moments)
        implements KnownFieldsOnly {

    static final String KEY = "[a-z0-9]+(-[a-z0-9]+)*";
    static final String KEY_MESSAGE = "Use lowercase letters, digits and single hyphens for the key.";
    /** Days are decimals here, so that the check can refuse half a day. As an integer, 0.5 would be read as 0. */
    public static final String WHOLE_DAYS = "Use a whole number of days.";

    /** Something to reach, on a date or some days after a person joined. */
    @Schema(name = "PlanMilestone")
    public record Milestone(
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotNull(message = "Give the milestone a key.")
            @Size(max = 64, message = "Use at most 64 characters for the key.")
            @Pattern(regexp = KEY, message = KEY_MESSAGE)
            String key,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotBlank(message = "Give the milestone a name.")
            @Size(max = 120, message = "Use at most 120 characters for the name.")
            String name,

            @Schema(implementation = String.class, example = "2027-01-15") @Nullable
            LocalDate date,

            @Min(value = 0, message = "Use 0 or more days after joining.")
            @Max(value = 730, message = "Use at most 730 days after joining.")
            @Digits(integer = Integer.MAX_VALUE, fraction = 0, message = WHOLE_DAYS)
            @Nullable
            BigDecimal daysAfterJoining)
            implements KnownFieldsOnly {}

    /** A good time to help. The stored JSON holds the type names. */
    // The mapping names the values that Jackson writes: without it OpenAPI takes the schema names as the values.
    @Schema(
            name = "PlanMoment",
            discriminatorProperty = "type",
            discriminatorMapping = {
                @DiscriminatorMapping(value = "AROUND_MILESTONE", schema = AroundMilestone.class),
                @DiscriminatorMapping(value = "WEEKLY", schema = Weekly.class),
            })
    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = AroundMilestone.class, name = "AROUND_MILESTONE"),
        @JsonSubTypes.Type(value = Weekly.class, name = "WEEKLY"),
    })
    sealed interface Moment extends KnownFieldsOnly {
        String key();

        LocalTime time();

        String help();
    }

    /** @param days days from the milestone: -3 is three days before it, 1 is the day after it */
    @Schema(name = "AroundMilestonePlanMoment")
    record AroundMilestone(
            @Schema(requiredMode = RequiredMode.NOT_REQUIRED)
            @NotNull(message = "Give the moment a key.")
            @Size(max = 64, message = "Use at most 64 characters for the key.")
            @Pattern(regexp = KEY, message = KEY_MESSAGE)
            String key,

            @Schema(requiredMode = RequiredMode.NOT_REQUIRED, description = "The key of the milestone")
            @NotNull(message = "Choose the milestone.")
            String milestone,

            @Schema(
                    requiredMode = RequiredMode.NOT_REQUIRED,
                    description = "Days from the milestone. A negative number is before it")
            @Min(value = -60, message = "Use at most 60 days before the milestone.")
            @Max(value = 60, message = "Use at most 60 days after the milestone.")
            @NotNull(message = "Say how many days before or after the milestone.")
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

    @Schema(name = "WeeklyPlanMoment")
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
