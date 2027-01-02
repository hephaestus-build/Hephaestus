package de.tum.cit.aet.hephaestus.plans.participants;

import io.swagger.v3.oas.annotations.media.Schema;

/** What a person says about a milestone of a plan. Only the person sets it: Hephaestus never marks one as done. */
@Schema(name = "OwnMilestoneStatus")
public enum OwnMilestoneStatus {
    OPEN,
    DONE,
    LEFT_OUT
}
