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
		description: "The step is in progress.",
	},
	SUCCEEDED: {
		label: "Done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The step finished.",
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
	READ_DENIED: "The step didn’t have permission to read the requested data.",
	SOURCE_UNAVAILABLE: "The requested data was unavailable.",
	TIMED_OUT: "The step ran past its time limit.",
	MODEL_FAILED: "The model gave no answer that the step could use.",
	LIMIT: "The step reached a limit.",
	INVALID_OUTPUT: "The step gave back something that Hephaestus can’t store.",
	PROGRAM_FAILED: "The review program failed in this step.",
	CALL_UNKNOWN: "Couldn’t confirm a model call after a retry.",
};

/** For a reason that a newer server sends. */
export const UNKNOWN_STEP_REASON = "Hephaestus recorded a reason that this page doesn’t know yet.";
