import {
	CircleAlertIcon,
	CircleCheckIcon,
	CircleDashedIcon,
	CircleMinusIcon,
	TrendingDownIcon,
	TrendingUpIcon,
} from "lucide-react";
import type { ReactElement } from "react";

import {
	definitionFor,
	isKnownValue,
	type StatusDefs,
	statusToneClass,
	statusValues,
	UNKNOWN_STATUS_DEF,
} from "@/components/patterns/status/status-def";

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
		description: "Your newest work met this less than half of the time.",
	},
	MIXED: {
		label: "Mixed",
		icon: CircleMinusIcon,
		badgeVariant: "warning",
		description:
			"Your newest work met this at least half of the time, and less than four times in five.",
	},
	GOING_WELL: {
		label: "Going well",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "Your newest work met this at least four times in five.",
	},
	NOT_ENOUGH_YET: {
		label: "Not enough yet",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "Fewer than four pieces of your work have an answer in the last 90 days.",
	},
};

/** How an answer that is partly met counts. It stands wherever a status sentence stands alone. */
export const PARTLY_MET_COUNTS_HALF = "A partly met answer counts as half.";

/** What a status reads. The sentences of the registry follow the same rule, so change them together. */
export const STATUS_BASIS = `Each question has a status from your eight newest pieces of work with an answer, in the last 90 days. ${PARTLY_MET_COUNTS_HALF}`;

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

interface Question {
	key: string;
	/** The question, in full. */
	question: string;
}

/** A question about the reader's own work. It always has a status: "Not enough yet" is one. */
export interface OwnQuestion extends Question {
	status: QuestionStatus;
	change?: QuestionChange;
}

const COUNTED = Symbol("counted");

/**
 * A question about the work of everyone. It has a count of Checks and can carry no status and no
 * change: a count says nothing about one person. Only `countedQuestion` makes one.
 */
export interface CountedQuestion extends Question {
	/** How many Checks answered it. */
	checks: number;
	status?: never;
	change?: never;
	readonly [COUNTED]: true;
}

/**
 * A question of everyone from its three fields. It copies nothing else, so a status on the source
 * stays behind. A type cannot see a field that a narrower type hides, so an object that is spread
 * into this shape does not compile.
 */
export function countedQuestion({
	key,
	question,
	checks,
}: Question & { checks: number }): CountedQuestion {
	return { key, question, checks, [COUNTED]: true };
}

/** A learning outcome with the questions that say something about it. */
export interface OutcomeEvidence<Q> {
	key: string;
	name: string;
	questions: readonly Q[];
}

/**
 * What Reviews say about the questions of one place, in one of two shapes. The reader's own work
 * has statuses and can have open feedback cards. The work of everyone has counts and none of that,
 * so a screen for everyone has nothing personal that it could show.
 */
export type ScopedEvidence = (
	| {
			scope: "me";
			questions: readonly OwnQuestion[];
			/** The learning outcomes of a competency. Their questions are in `questions` too. */
			outcomes?: readonly OutcomeEvidence<OwnQuestion>[];
			/** The reader's open feedback cards about this place, and the link to them, without its text. */
			feedback?: { open: number; link: ReactElement };
	  }
	| {
			scope: "everyone";
			questions: readonly CountedQuestion[];
			outcomes?: readonly OutcomeEvidence<CountedQuestion>[];
			feedback?: never;
	  }
) & { reader: Reader };

export type EvidenceScope = ScopedEvidence["scope"];

/**
 * Whose data a part shows. With the scope, it names one view of one account in one workspace. A
 * part that has both scopes mounts again all that it holds when one of the three changes. So
 * nothing that was open for one reader stays on the screen for another.
 */
export interface Reader {
	workspace: string;
	account: string;
}

export function readerKey(scope: EvidenceScope, { workspace, account }: Reader): string {
	return JSON.stringify([scope, workspace, account]);
}

/** Each question once. A question that two competencies share comes twice in a list over them. */
export function distinctQuestions<Q extends { key: string }>(questions: readonly Q[]): Q[] {
	return [...new Map(questions.map((question) => [question.key, question])).values()];
}

export type QuestionStatusCounts = Partial<Record<QuestionStatus, number>>;

/** How many questions have each status. A question that comes twice counts once. */
export function countQuestionStatuses(
	questions: readonly Pick<OwnQuestion, "key" | "status">[],
): QuestionStatusCounts {
	const counts: QuestionStatusCounts = {};
	for (const { status } of distinctQuestions(questions)) {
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

/**
 * Each status that has a question, in the order of the registry. A newer server can send a status
 * that this build does not name. Its questions count as Unknown, last, so that the parts still add
 * up to the number of questions.
 */
export function questionStatusSegments(counts: QuestionStatusCounts) {
	const unknown = Object.entries(counts)
		.filter(([status]) => !isKnownValue(QUESTION_STATUS_DEFS, status))
		.reduce((sum, [, count]) => sum + count, 0);
	return [
		...statusValues(QUESTION_STATUS_DEFS).map((status) => ({
			status,
			count: counts[status] ?? 0,
			colorClass: statusColorClass(status),
			...QUESTION_STATUS_DEFS[status],
		})),
		{
			status: "UNKNOWN" as const,
			count: unknown,
			colorClass: "text-muted-foreground/75",
			...UNKNOWN_STATUS_DEF,
		},
	].filter(({ count }) => count > 0);
}
