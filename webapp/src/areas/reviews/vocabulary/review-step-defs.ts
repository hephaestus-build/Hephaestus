import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleSlashIcon,
	LoaderIcon,
	UnplugIcon,
} from "lucide-react";

import type { ReviewStepKind, ReviewStepReason, ReviewStepState } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

export const REVIEW_STEP_STATE_DEFS: StatusDefs<ReviewStepState> = {
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "The step has started and has not ended yet.",
	},
	SUCCEEDED: {
		label: "Done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The step ran to its end.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "The step ended with an error.",
	},
	INTERRUPTED: {
		label: "Interrupted",
		icon: UnplugIcon,
		badgeVariant: "warning",
		description: "The attempt ended before the step did.",
	},
	CANCELLED: {
		label: "Cancelled",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "The step was stopped before it finished.",
	},
};

export const REVIEW_STEP_KIND_LABELS: Record<ReviewStepKind, string> = {
	WORKFLOW: "Workflow",
	READ: "Reads the work",
	AGENT: "Asks an agent",
	CODE: "Runs code",
};

export const REVIEW_STEP_REASON_SENTENCES: Record<ReviewStepReason, string> = {
	READ_DENIED: "The step was not allowed to read what it asked for.",
	SOURCE_UNAVAILABLE: "What the step asked for was not available.",
	TIMED_OUT: "The step ran past its time limit.",
	MODEL_FAILED: "The model gave no answer that the step could use.",
	LIMIT: "The step reached a limit.",
	INVALID_OUTPUT: "The step gave back something that Hephaestus cannot store.",
	PROGRAM_FAILED: "The review program failed in this step.",
	CALL_UNKNOWN: "Hephaestus could not confirm a model call after a retry.",
};

/** For a reason that a newer server sends. */
export const UNKNOWN_STEP_REASON = "Hephaestus recorded a reason that this page does not know yet.";
