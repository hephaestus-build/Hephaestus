import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleDashedIcon,
	CircleMinusIcon,
	TrendingDownIcon,
	TrendingUpIcon,
} from "lucide-react";

import {
	definitionFor,
	type StatusDefs,
	statusToneClass,
	statusValues,
} from "@/components/patterns/status/status-def";

/** Whose Checks a screen reads: the reader's own, or those of everyone in the workspace. */
export type EvidenceScope = "me" | "everyone";

/**
 * Where a person stands on one question, from their newest answered work. Only answers to the same
 * question compare, so a status belongs to a question and never to a competency or a practice.
 */
export type QuestionStatus = "NEEDS_ATTENTION" | "MIXED" | "GOING_WELL" | "NOT_ENOUGH_YET";

/** In the order of the ring and of each list of counts: what needs attention comes first. */
export const QUESTION_STATUS_DEFS: StatusDefs<QuestionStatus> = {
	NEEDS_ATTENTION: {
		label: "Needs attention",
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "Less than half of your newest work met this.",
	},
	MIXED: {
		label: "Mixed",
		icon: CircleMinusIcon,
		badgeVariant: "warning",
		description: "Some of your newest work met this, and some did not.",
	},
	GOING_WELL: {
		label: "Going well",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "Most of your newest work met this.",
	},
	NOT_ENOUGH_YET: {
		label: "Not enough yet",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "Fewer than four pieces of your work have an answer in the last 90 days.",
	},
};

/** A question without a clear change has none. No screen shows "no change". */
export type QuestionChange = "IMPROVING" | "DECLINING";

export const QUESTION_CHANGE_DEFS: StatusDefs<QuestionChange> = {
	IMPROVING: {
		label: "Met more often",
		icon: TrendingUpIcon,
		badgeVariant: "success",
		description: "Your four newest pieces of work met this more often than the four before.",
	},
	DECLINING: {
		label: "Met less often",
		icon: TrendingDownIcon,
		badgeVariant: "destructive",
		description: "Your four newest pieces of work met this less often than the four before.",
	},
};

/** One question of the Reviews, with what they say about it in the period. */
export interface QuestionEvidence {
	key: string;
	/** The question, in full. */
	question: string;
	/** How many Checks answered it. */
	checks: number;
	/** The reader's own status. A screen that shows everyone has none: a count is no status of a person. */
	status?: QuestionStatus;
	change?: QuestionChange;
}

export type QuestionStatusCounts = Partial<Record<QuestionStatus, number>>;

/**
 * How many questions have each status. A question that two competencies share comes twice in a list
 * over them and counts once.
 */
export function countQuestionStatuses(
	questions: readonly Pick<QuestionEvidence, "key" | "status">[],
): QuestionStatusCounts {
	const counts: QuestionStatusCounts = {};
	const counted = new Set<string>();
	for (const { key, status } of questions) {
		if (status === undefined || counted.has(key)) {
			continue;
		}
		counted.add(key);
		counts[status] = (counts[status] ?? 0) + 1;
	}
	return counts;
}

/**
 * The colour of a status on an arc and on the icon of a count. "Not enough yet" is no verdict, so it
 * takes a grey. At this strength the grey keeps 3:1 against the background, which WCAG 2.2 SC 1.4.11
 * asks of a chart part.
 */
const statusColorClass = (status: QuestionStatus) =>
	status === "NOT_ENOUGH_YET"
		? "text-muted-foreground/75"
		: statusToneClass(definitionFor(QUESTION_STATUS_DEFS, status).badgeVariant);

/** Each status that has a question, in the order of the registry. */
export function questionStatusSegments(counts: QuestionStatusCounts) {
	return statusValues(QUESTION_STATUS_DEFS)
		.map((status) => ({
			status,
			count: counts[status] ?? 0,
			colorClass: statusColorClass(status),
			...QUESTION_STATUS_DEFS[status],
		}))
		.filter(({ count }) => count > 0);
}
