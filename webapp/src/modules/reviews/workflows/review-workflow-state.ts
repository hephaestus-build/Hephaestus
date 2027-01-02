import {
	CircleCheckIcon,
	CircleDashedIcon,
	CircleOffIcon,
	ClockIcon,
	type LucideIcon,
} from "lucide-react";

import type { ReviewWorkflow } from "@/api/types.gen";
import type { StatusDef } from "@/components/patterns/status/status-def";
import { REVIEW_STOP_REASON_SENTENCES } from "@/domain/reviews/review-status-defs";

const look = (
	label: string,
	icon: LucideIcon,
	badgeVariant: StatusDef["badgeVariant"],
	description: string,
) => ({ label, icon, badgeVariant, description }) satisfies StatusDef;

const OPEN = look(
	"Not answered yet",
	ClockIcon,
	"secondary",
	"The review still has to answer this workflow.",
);
const ANSWERED = look(
	"Answered",
	CircleCheckIcon,
	"secondary",
	"The review answered the questions of this workflow.",
);
/** The server gives an answered workflow a reason when some of its questions have no answer. */
const PARTLY_ANSWERED = look(
	"Partly answered",
	CircleDashedIcon,
	"outline",
	"Some questions of this workflow have no answer.",
);
const NO_ANSWER = look(
	"No answer",
	CircleOffIcon,
	"outline",
	"The review ended without an answer to this workflow. This says nothing about the work.",
);

/** How a review stands with one of its workflows. */
export function reviewWorkflowDef({
	state,
	reason,
}: Pick<ReviewWorkflow, "state" | "reason">): StatusDef {
	if (state === "WITHHELD") {
		return NO_ANSWER;
	}
	if (state === "ANSWERED") {
		return reason === undefined ? ANSWERED : PARTLY_ANSWERED;
	}
	return OPEN;
}

const INVALID_ANSWER = "Its answer did not meet the requirements, so it was left out.";

/** Why a run ended, and the reasons whose usual sentence speaks about one practice or the whole review. */
const WORKFLOW_REASONS: Readonly<Record<string, string>> = {
	NO_RESULT: "It ended without an answer.",
	WORKFLOW_FAILED: "The workflow has a fault, so it gave no answer.",
	STOPPED: "It was stopped before it gave an answer.",
	START_UNCONFIRMED: "Hephaestus could not confirm that it started.",
	INELIGIBLE: "The work did not qualify for it.",
	SUPERSEDED: "Newer work replaced the version that it reads.",
	INCOMPLETE: "It did not reach everything that it asks about.",
	WITHHELD: "Hephaestus was not permitted to read a part of the work, or to keep an answer.",
	TOO_LARGE: "A part of the work was too large to read.",
	UNREADABLE: "A part of the work could not be read.",
	NO_ACCESS: "A part of the work is not open to Hephaestus.",
	LIMIT: "The work has more parts than one review reads.",
	FAILED: "One of its checks failed.",
	NOT_RUN: "The review ended before it got to this workflow.",
	EXECUTION_INCOMPLETE: "The review ended before it got to this workflow.",
	READINESS_REFUSED: "Something that it needs was not ready.",
	CHECKS_PENDING: "It needs the CI checks of this commit, and they had not finished.",
	CHECKS_AWAITING_APPROVAL:
		"The CI checks of this commit wait for a maintainer to approve their workflows.",
	NO_CHECKS_REPORTED: "It needs the CI checks of this commit, and none were reported.",
	EARLIER_CHECK: "An earlier review of this version has the answer.",
	ROLE_UNAVAILABLE: "Nobody whom Hephaestus may review here holds the role that it asks about.",
	CONSENT_WITHHELD: "Consent to read this work is missing.",
	OUTSIDE_REVIEW_SCOPE: "This work or this person is outside the workspace’s review scope.",
	BOT_AUTHOR: "A bot opened this work.",
	BOT_REVIEWER: "A bot wrote this review.",
	MODEL_PURPOSE_UNKNOWN:
		"It needs a kind of model that this version of Hephaestus does not know. A workspace admin can change that.",
	WORKSPACE_INACTIVE: "The workspace was not active.",
	VERSION_UNAVAILABLE: "The submitted version that it reads is no longer available.",
	LINKED_WORK_NOT_ACCESSIBLE: "It needs work in another repository that Hephaestus did not read.",
	TIME_LIMIT: "The time limit was reached.",
	BUDGET_REACHED: "The budget limit was reached.",
	RESOURCE_LIMIT: "A resource limit was reached.",
	WAIT_EXPIRED: "The wait ended before a reply arrived.",
	PROVIDER_FAILED: "The model provider could not complete the request.",
	MODEL_UNBOUND: "It needs a model.",
	UNCERTAIN: "The provider could not confirm what happened.",
	UNAVAILABLE: "A source that it reads was not available.",
	UNSUPPORTED: "A source that it reads does not support the request.",
	EXPIRED: "The evidence expired.",
	ERASED: "The evidence was removed.",
	INVALID_ANSWER,
	INVALID_FIELD: INVALID_ANSWER,
	INVALID_JSON: INVALID_ANSWER,
	INVALID_READ: INVALID_ANSWER,
	TOO_LONG: INVALID_ANSWER,
	ANSWER_TOO_LONG: INVALID_ANSWER,
	BAD_QUOTE: INVALID_ANSWER,
	BAD_TARGET: INVALID_ANSWER,
	CONTRADICTION: INVALID_ANSWER,
	DUPLICATE_RESULT: INVALID_ANSWER,
	UNPROVEN_ABSENCE: INVALID_ANSWER,
};

/**
 * Each can come from the AI choice of somebody else. On a person's own page the server gives
 * `ROLE_UNAVAILABLE` for a missing consent, and the run `WITHHELD` for an answer that it may not keep.
 */
const ONLY_FOR_ADMINS: ReadonlySet<string> = new Set([
	"ROLE_UNAVAILABLE",
	"CONSENT_WITHHELD",
	"WITHHELD",
]);

/**
 * Why a workflow has no answer, or why some of its questions have none. Absent without a reason.
 * The person whose work it is reads no cause that can be the choice of somebody else.
 */
export function reviewWorkflowReason(
	{ state, reason }: Pick<ReviewWorkflow, "state" | "reason">,
	own: boolean,
): string | undefined {
	if (reason === undefined) {
		return undefined;
	}
	if (own && ONLY_FOR_ADMINS.has(reason)) {
		return state === "ANSWERED"
			? "A part of it was not reviewed. This says nothing about the work."
			: "It was not reviewed. This says nothing about the work.";
	}
	return WORKFLOW_REASONS[reason] ?? stopReason(reason) ?? "The reason is unavailable.";
}

function stopReason(reason: string): string | undefined {
	return Object.hasOwn(REVIEW_STOP_REASON_SENTENCES, reason)
		? (REVIEW_STOP_REASON_SENTENCES as Readonly<Record<string, string>>)[reason]
		: undefined;
}
