import type { EvidencePiece } from "@/api/types.gen";
import { diff } from "@/domain/evidence/fixtures";

import type { PictureCheck } from "@/modules/reviews/workflows/picture";
import {
	commentClarity,
	namesIssue,
	openThreads,
	requestAnswered,
	untestedLines,
} from "@/modules/reviews/workflows/picture-fixtures";

/** A review comment that only says "Fix this." on the cited line. */
export const bareComment = {
	...diff,
	comment: { ...diff.comment, text: "Fix this." },
	suggestion: undefined,
} satisfies EvidencePiece;

const judge = { by: "MODEL", name: "harbor-judge-2" } as const;
const readForComment = ["the comment", "its thread", "the lines that it points to"];

/** A rubric, answered by a model. A second look tried to refute the answer and did not. */
export const unclearComment: PictureCheck = {
	criterion: commentClarity,
	subject: "the comment of lane on overnight.ts, line 43",
	outcome: { status: "ANSWERED", answer: "unclear" },
	explanation: "The comment asks for a fix. It does not say what is wrong with the comparison.",
	evaluations: [
		{
			...judge,
			status: "ANSWERED",
			answer: "unclear",
			estimate: { unclear: 88, partly: 11, clear: 1 },
		},
		{ ...judge, status: "ANSWERED", answer: "unclear" },
	],
	read: readForComment,
	notRead: [],
	findings: [
		{ id: "f1", kind: "PROBLEM", statement: "Two comments do not say what should change." },
	],
};

/** Two looks gave different answers, so the Check has no answer. Both answers stay visible. */
export const looksDisagree: PictureCheck = {
	...unclearComment,
	outcome: { status: "INCONCLUSIVE", reason: "EVALUATORS_DISAGREE" },
	explanation: undefined,
	evaluations: [
		{ ...judge, status: "ANSWERED", answer: "unclear" },
		{ ...judge, status: "ANSWERED", answer: "partly" },
	],
	findings: [],
};

/** The model answered, and its own estimate of that answer was too low for the answer to stand. */
export const notSureEnough: PictureCheck = {
	...unclearComment,
	outcome: { status: "INCONCLUSIVE", reason: "BELOW_THRESHOLD" },
	explanation: undefined,
	evaluations: [
		{
			...judge,
			status: "ANSWERED",
			answer: "partly",
			estimate: { partly: 52, unclear: 41, clear: 7 },
		},
	],
	findings: [],
};

/** The model declined to answer. */
export const refused: PictureCheck = {
	...unclearComment,
	outcome: { status: "INCONCLUSIVE", reason: "REFUSED" },
	explanation: undefined,
	evaluations: [{ ...judge, status: "REFUSED" }],
	findings: [],
};

/** A category with an answer that reads as a strength. One call answered. */
export const declinedRequest: PictureCheck = {
	criterion: requestAnswered,
	subject: "the comment of lane on overnight.ts, line 43",
	outcome: { status: "ANSWERED", answer: "declined" },
	explanation: "The author answers that the two times can match at a short stop.",
	evaluations: [{ ...judge, status: "ANSWERED", answer: "declined" }],
	read: [...readForComment, "the commits after the comment"],
	notRead: [],
	findings: [],
};

/** A decision that a rule takes from the description and the branch. */
export const issueNamed: PictureCheck = {
	criterion: namesIssue,
	subject: "the pull request #93",
	outcome: { status: "ANSWERED", answer: "met" },
	explanation: "The branch name holds the issue number 88.",
	evaluations: [{ by: "RULE", name: "issue-reference", status: "ANSWERED", answer: "met" }],
	read: ["the description", "the name of the branch"],
	notRead: [],
	findings: [],
};

/** A measurement. It has no reading, so it stays on its Review. */
export const oneOpenThread: PictureCheck = {
	criterion: openThreads,
	subject: "the pull request #93",
	outcome: { status: "ANSWERED", measured: { value: 1, of: 12 } },
	explanation: "One of 12 review threads was not resolved at the merge commit.",
	evaluations: [
		{ by: "RULE", name: "open-threads", status: "ANSWERED", measured: { value: 1, of: 12 } },
	],
	read: ["the review threads"],
	notRead: [],
	findings: [{ id: "f2", kind: "PROBLEM", statement: "A question about retries has no answer." }],
};

/** A measurement that a tool returns. The question names nobody whom the work expects it of. */
export const untestedLinesOfFile: PictureCheck = {
	criterion: untestedLines,
	subject: "the file overnight.ts",
	outcome: { status: "ANSWERED", measured: { value: 6, of: 48 } },
	evaluations: [
		{ by: "TOOL", name: "coverage", status: "ANSWERED", measured: { value: 6, of: 48 } },
	],
	read: ["the coverage report of the last pipeline"],
	notRead: [],
	findings: [],
};

/** Something required was not read, so nothing answered. */
export const noAnswer: PictureCheck = {
	criterion: requestAnswered,
	subject: "the comment of lane on overnight.ts, line 43",
	outcome: { status: "INCONCLUSIVE", reason: "NOT_ENOUGH_EVIDENCE" },
	explanation: "Not read to the end: the commits.",
	evaluations: [],
	read: readForComment,
	notRead: [{ name: "Commits", reason: "GitHub did not answer in time." }],
	findings: [],
};

/** A rule found that the question does not apply to this comment. */
export const doesNotApply: PictureCheck = {
	criterion: commentClarity,
	subject: "the comment of robin on overnight.ts, line 43",
	outcome: { status: "NOT_APPLICABLE" },
	explanation: "The comment is a reply and asks for no change.",
	evaluations: [{ by: "RULE", status: "NOT_APPLICABLE" }],
	read: ["the comment"],
	notRead: [],
	findings: [],
};
