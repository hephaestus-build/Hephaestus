import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleSlashIcon,
	ClockIcon,
	LoaderIcon,
} from "lucide-react";

import type { Call } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import type { StatusDef, StatusDefs } from "@/components/patterns/status/status-def";

export const WAITING_CALL: StatusDef = {
	label: "Waiting",
	icon: ClockIcon,
	badgeVariant: "outline",
	description: "The call was requested and has yet to start.",
};

export const REVIEW_CALL_STATE_DEFS: StatusDefs<Call["status"]> = {
	RUNNING: {
		label: "Running",
		icon: LoaderIcon,
		badgeVariant: "secondary",
		description: "The call has started and is still running.",
	},
	SUCCEEDED: {
		label: "Done",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The call finished.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "The call ended with an error.",
	},
	STOPPED: {
		label: "Stopped",
		icon: CircleSlashIcon,
		badgeVariant: "warning",
		description: "The call stopped before it finished.",
	},
};

export const REVIEW_CALL_KIND_LABELS: Record<Call["kind"], string> = {
	WORKFLOW: "Workflow",
	AGENT: "Agent",
};

export const REVIEW_CALL_MODEL_LABELS: Record<NonNullable<Call["model"]>, string> = {
	quick: "Quick",
	strong: "Strong",
};

export const REVIEW_CALL_REASONS = {
	NOT_CAPTURED: "Source not captured",
	NO_ACCESS: "Access denied",
	MODEL_FAILED: "Model failed",
	TIME: "Time limit reached",
	BUDGET: "Budget reached",
	LIMIT: "Limit reached",
	WORKFLOW_FAILED: "Workflow failed",
	PROVIDER_AWAY: "Model provider unavailable",
	INTERRUPTED: "Review interrupted",
};
