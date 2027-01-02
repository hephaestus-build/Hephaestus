package de.tum.cit.aet.hephaestus.plans.steps;

import io.swagger.v3.oas.annotations.media.Schema;

/** What a person says about a step of a program. Only the person sets it: Hephaestus never marks one as done. */
@Schema(name = "OwnStepStatus")
enum OwnStepStatus {
    OPEN,
    DONE
}
