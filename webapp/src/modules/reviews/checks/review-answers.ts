import type {
	AnswerStatus,
	AskedCriterion,
	EarlierAnswer,
	NotCheckedReason,
	QuestionCheck,
	RecordedCheck,
	WorkEvidence,
	WorkFinding,
} from "@/api/types.gen";
import { formatNumber } from "@/lib/numbers";

import {
	type AnswerOption,
	type CheckResult,
	noAnswer,
	resultDef,
} from "@/domain/reviews/check-answer";

const ANSWER_FORMS = { DECISION: "decision", RUBRIC: "rubric", CATEGORY: "category" } as const;

interface Answer {
	status: AnswerStatus;
	inconclusiveReason?: string;
	optionKey?: string;
	value?: number;
	total?: number;
}

/** The Finding as it stands today. A review shows its own version, and a later one can have changed or ended it. */
export function today({ now, versionId, state, statement, quoteHidden }: WorkFinding) {
	return now ?? { versionId, state, statement, quoteHidden };
}

/** What a Check says, in the words of the question that it answers. */
export function resultOf(criterion: AskedCriterion, answer: Answer): CheckResult {
	const { status, inconclusiveReason, optionKey, value, total } = answer;
	if (status !== "ANSWERED") {
		return noAnswer(status, inconclusiveReason);
	}
	if (criterion.form === "MEASUREMENT") {
		return {
			status,
			answer: {
				form: "measurement",
				value: value ?? 0,
				of: total,
				unit: criterion.unit ?? "",
			},
		};
	}
	return {
		status,
		answer: {
			form: ANSWER_FORMS[criterion.form],
			option: optionOf(criterion, optionKey ?? ""),
		},
	};
}

function optionOf({ options }: AskedCriterion, key: string): AnswerOption {
	return options.find((option) => option.key === key) ?? { key, label: key };
}

type WordedAnswer = Pick<
	QuestionCheck,
	"status" | "inconclusiveReason" | "answer" | "interpretation" | "value" | "total" | "unit"
>;

/** What a Check says where only its own words are known, without the options of the question. */
export function resultOfQuestion(check: WordedAnswer): CheckResult {
	const { status, inconclusiveReason, interpretation } = check;
	if (status !== "ANSWERED") {
		return noAnswer(status, inconclusiveReason);
	}
	const { value, total: of, unit = "", answer: label = "" } = check;
	return {
		status,
		answer:
			value === undefined
				? { form: "category", option: { key: label, label, interpretation } }
				: { form: "measurement", value, of, unit },
	};
}

export function earlierAnswer(criterion: AskedCriterion, before: EarlierAnswer): string {
	return resultDef(resultOf(criterion, before)).label;
}

const PARTS: ReadonlyMap<string, string> = new Map([
	["text", "Description"],
	["changed_file", "File"],
	["ci_job", "CI job"],
]);

/** Which part of the work it is. Absent for the work as a whole, which the page already names. */
export function partOf({
	partType,
	partKey,
}: Pick<RecordedCheck, "partType" | "partKey">): string | undefined {
	if (partType === undefined) {
		return undefined;
	}
	const label = PARTS.get(partType) ?? inWords(partType);
	if (partType === "changed_file" && partKey !== undefined) {
		return `${label} ${partKey}`;
	}
	return partType === "commit" && partKey !== undefined ? `${label} ${partKey.slice(0, 7)}` : label;
}

/** "issue_author" as a label: "Issue author". */
export function inWords(key: string): string {
	const words = key.replaceAll("_", " ");
	return `${words.charAt(0).toUpperCase()}${words.slice(1)}`;
}

/** "src/Members.java, lines 41–43", or the part where the place is in no file. */
export function placeOf(evidence: WorkEvidence): string {
	const { partType, partKey, startLine, endLine } = evidence;
	const path = partType === "changed_file" || partType === "file" ? partKey : undefined;
	const place = path ?? partOf(evidence) ?? "The work";
	// A comment has no lines of its own worth a number: its quote is the whole place.
	if (path === undefined || startLine === undefined) {
		return place;
	}
	return endLine === undefined || endLine === startLine
		? `${place}, line ${startLine}`
		: `${place}, lines ${startLine}–${endLine}`;
}

const NOT_CHECKED: Record<NotCheckedReason, string> = {
	NOT_SELECTED: "not chosen for this review",
	TOO_LARGE: "too large to read",
	UNREADABLE: "could not be read",
	NO_ACCESS: "not open to Hephaestus",
	LIMIT: "over the limit of one review",
	FAILED: "the check failed",
	CORRECTION_STANDS: "corrected by a person, and still right",
	NOT_REVIEWED: "not reviewed",
};

/** What the review left without an answer, and why: "2 too large to read, 1 not reviewed". */
export function notCheckedText({ notChecked }: AskedCriterion): string | undefined {
	return notChecked.length === 0
		? undefined
		: notChecked
				.map(({ reason, count }) => `${formatNumber(count)} ${NOT_CHECKED[reason]}`)
				.join(", ");
}
