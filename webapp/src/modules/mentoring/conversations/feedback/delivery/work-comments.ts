import {
	CircleCheckIcon,
	CircleSlashIcon,
	ClockIcon,
	MessageCircleQuestionIcon,
	SendIcon,
	Trash2Icon,
} from "lucide-react";
import type { FeedbackDeliveries } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** `unconfirmed`: Hephaestus tried to send it. Nobody could confirm that it is on the work. */
export type CommentState = "waiting" | "sending" | "sent" | "unconfirmed" | "leftOut" | "removed";

/** What the author of the work can do about a comment, or what became of their request. */
export type CommentRemoval = "available" | "asked" | "held" | "failed";

/** What Hephaestus planned to say or said on the work itself. */
export interface WorkComment {
	id: string;
	state: CommentState;
	/** The problems that it tells, each in one sentence. Empty where this review does not have them. */
	problems: readonly string[];
	/** The last answer of a person to whether an unconfirmed comment is on the work. */
	answered?: { by?: string; at?: Date };
	/** Absent when Hephaestus cannot remove it, or this reader may not ask. */
	removal?: CommentRemoval;
	/** Names the comment in a request to remove it. Only the author of the work has it. */
	removalKey?: string;
}

export const COMMENT_STATE_DEFS: StatusDefs<CommentState> = {
	waiting: {
		label: "Waiting",
		icon: ClockIcon,
		badgeVariant: "outline",
		description: "Hephaestus has not sent it yet.",
	},
	sending: {
		label: "Being sent",
		icon: SendIcon,
		badgeVariant: "secondary",
		description: "Hephaestus is sending it now.",
	},
	sent: {
		label: "Sent",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "It was posted on the work.",
	},
	unconfirmed: {
		label: "Not confirmed",
		icon: MessageCircleQuestionIcon,
		badgeVariant: "warning",
		description: "Hephaestus tried to send it. Nobody could confirm that it is on the work.",
	},
	leftOut: {
		label: "Left out",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description: "Hephaestus decided not to post it on the work.",
	},
	removed: {
		label: "Removed",
		icon: Trash2Icon,
		badgeVariant: "outline",
		description: "Hephaestus removed it from the work.",
	},
};

/** The problems of a check, by which a comment says what it tells. */
export interface CheckedProblems {
	problems: readonly { id: string; summary: string }[];
}

const COMMENT_STATES = new Map<string, CommentState>([
	["PLANNED", "waiting"],
	["SAYING", "sending"],
	["SAID", "sent"],
	["CLOSED", "leftOut"],
]);

const COMMENT_REMOVALS = new Map<string | undefined, CommentRemoval>([
	["AVAILABLE", "available"],
	["ASKED", "asked"],
	["HELD", "held"],
	["FAILED", "failed"],
]);

/**
 * The comments of the feedback plan. One comment can tell several problems: its entries share a key
 * until somebody confirms it, and for the author of the work also after that. A state that this build does not know is left out.
 */
export function workComments(
	plan: FeedbackDeliveries,
	checks: readonly CheckedProblems[],
): WorkComment[] {
	const summaries = new Map(
		checks.flatMap((check) => check.problems.map(({ id, summary }) => [id, summary] as const)),
	);
	const comments = new Map<string, WorkComment>();
	for (const entry of plan.entries) {
		let state = entry.unsure ? "unconfirmed" : COMMENT_STATES.get(entry.state);
		if (state === undefined) {
			continue;
		}
		// Hephaestus never writes this comment again. A send after its removal only tries to take it back.
		if (entry.removal === "REMOVED") {
			state = "removed";
		}
		const id = entry.sendKey ?? entry.commentKey ?? `${entry.problemId}/${entry.person ?? ""}`;
		const summary = summaries.get(entry.problemId);
		const problems = comments.get(id)?.problems ?? [];
		comments.set(id, {
			id,
			state,
			problems: summary === undefined ? problems : [...new Set([...problems, summary])],
			answered:
				entry.decidedAt === undefined && entry.decidedBy === undefined
					? undefined
					: { by: entry.decidedBy, at: entry.decidedAt },
			removal: COMMENT_REMOVALS.get(entry.removal),
			removalKey: entry.commentKey,
		});
	}
	return [...comments.values()];
}
