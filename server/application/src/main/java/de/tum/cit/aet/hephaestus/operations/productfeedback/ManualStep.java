package de.tum.cit.aet.hephaestus.operations.productfeedback;

import io.swagger.v3.oas.annotations.media.Schema;

/** What an instance admin finishes on GitHub after the removal of an erased report's issue ended. */
@Schema(name = "ProductFeedbackCleanupManualStep") // The name in the published API.
enum ManualStep {
    /** The issue is scrubbed, and its edit history still shows the earlier text. */
    EDIT_HISTORY,
    /** Hephaestus could not scrub the issue, or could not show whether one is left. */
    UNFINISHED
}
