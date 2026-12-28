import { PencilIcon } from "lucide-react";

import type { MentoringComment } from "@/api/types.gen";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { FEEDBACK_COPY_STATE_DEFS } from "@/components/practice-vocabulary/feedback-copy-defs";

const COPY = FEEDBACK_COPY_STATE_DEFS;

const COMMENT_STATUS = {
	POSTED: COPY.POSTED,
	UPDATED: { ...COPY.POSTED, label: "Updated", icon: PencilIcon },
	REMOVED: COPY.RETRACTED,
	FAILED: COPY.FAILED,
	UNCONFIRMED: DELIVERY_STATE_DEFS.UNCONFIRMED,
	REMOVAL_FAILED: {
		...COPY.FAILED,
		label: "Removal failed",
		description: "Hephaestus could not remove the comment.",
	},
	PENDING: COPY.WRITE_STARTED,
} satisfies StatusDefs<MentoringComment["state"]>;

export function commentStatus(state: MentoringComment["state"]) {
	return definitionFor(COMMENT_STATUS, state);
}
