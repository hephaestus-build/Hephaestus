package de.tum.cit.aet.hephaestus.reviews.review;

import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Trials of practices (ADR 0118 decisions 8 and 9).
 *
 * @param retention how long a trial keeps its report after the trial ends. The report holds text cited from
 *     someone's work, so it is cleared then.
 */
@Validated
@ConfigurationProperties(prefix = "hephaestus.practices.trials")
public record PracticeTrialProperties(
        @DurationMin(hours = 1) @DefaultValue("P30D") Duration retention) {}
