import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleSlashIcon,
	ClockIcon,
	LoaderIcon,
} from "lucide-react";

import type {
	ReviewCallContentState,
	ReviewCallEffort,
	ReviewCallFailureReason,
	ReviewCallModel,
	ReviewCallState,
	ReviewCall,
} from "@/api/types.gen";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";

export const WAITING_CALL: StatusDef = {
	label: "Waiting",
	icon: ClockIcon,
	badgeVariant: "outline",
	description: "The call was requested and has yet to start.",
};

export const REVIEW_CALL_STATE_DEFS: StatusDefs<ReviewCallState> = {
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

export const REVIEW_CALL_KIND_LABELS: Record<ReviewCall["kind"], string> = {
	WORKFLOW: "Workflow",
	AGENT: "Asks an agent",
};

export const REVIEW_CALL_MODEL_LABELS: Record<ReviewCallModel, string> = {
	QUICK: "Quick",
	STRONG: "Strong",
};

export const REVIEW_CALL_EFFORT_LABELS: Record<ReviewCallEffort, string> = {
	LOW: "Low effort",
	MEDIUM: "Medium effort",
	HIGH: "High effort",
};

export const REVIEW_CALL_REASONS: Record<ReviewCallFailureReason, string> = {
	NOT_CAPTURED: "The call needed a source the review had not captured.",
	NO_ACCESS: "The call could not access a source it needed.",
	MODEL_FAILED: "The model did not give an answer that the call could use.",
	TIME: "The call reached its time limit.",
	BUDGET: "The call reached a budget limit.",
	LIMIT: "The call reached a limit.",
	WORKFLOW_FAILED: "The workflow failed during this call.",
	PROVIDER_AWAY: "The model provider was unavailable.",
	INTERRUPTED: "The review attempt ended before the call finished.",
};

/** The journal and the practice show the same failure, with a place when the workflow gave one. */
export function callFailureText(failure: {
	reason: ReviewCallFailureReason;
	message?: string;
	at?: string | null;
}): string {
	return [
		definitionFor(REVIEW_CALL_REASONS, failure.reason, undefined),
		failure.message,
		failure.at,
	]
		.filter(Boolean)
		.join(" · ");
}

export function reviewCallReason(reason: string): string {
	return definitionFor(REVIEW_CALL_REASONS, reason, "Unknown reason.");
}

const CALL_CONTENT: Record<ReviewCallContentState, string | undefined> = {
	KEPT: undefined,
	DELETED: "The details of this call are no longer available.",
	HIDDEN: "You do not have access to the details of this call.",
};

export function callContentMessage(state: ReviewCallContentState): string | undefined {
	return Object.hasOwn(CALL_CONTENT, state) ? CALL_CONTENT[state] : "Unknown call access state.";
}
