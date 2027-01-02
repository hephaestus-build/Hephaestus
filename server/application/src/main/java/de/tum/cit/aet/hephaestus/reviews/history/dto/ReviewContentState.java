package de.tum.cit.aet.hephaestus.reviews.history.dto;

import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.modulith.NamedInterface;

/**
 * What a read shows of a review's content (ADR 0167 decision 3). Only SHOWN carries practices and outcome counts. A
 * HIDDEN read carries the review's status, cost and coverage by process state, and its times as UTC days (ADR 0125
 * decision 14). The details also name the person who asked for the review (ADR 0202 decision 1).
 */
@Schema(
        description = "What this read shows of the review's content. HIDDEN: the review is of a board, which only the"
                + " members who open that board read. This read shows its status, cost, and coverage by process"
                + " state. A review's details also name the person who asked for it. Each of its times is the start of its UTC day, and a list sorts and filters it by that day."
                + " Its practices is empty and its checks is null.")
@OpenWireCode
@NamedInterface(name = "run-records", propagate = false)
public enum ReviewContentState {
    SHOWN,
    HIDDEN
}
