import type { WorkflowNode } from "@/modules/reviews/workflows/shared/workflow-graph";

import type { Criterion, PictureWorkflow, ReviewFacts } from "./picture";

const usefulComments = {
	kind: "PRACTICE",
	name: "Leave useful, specific review comments",
	text: "A comment that asks for a change says what to change and why.",
} as const;

/** A rubric: a quality with a described level for each answer. */
export const commentClarity: Criterion = {
	key: "comment-clarity",
	question: "Does the comment say what to change and why?",
	appliesWhen: "The comment asks for a change.",
	subject: "COMMENT",
	expectedOf: "The author of the comment",
	basis: usefulComments,
	form: "RUBRIC",
	options: [
		{
			key: "clear",
			label: "Clear",
			anchor: "It names the change and gives a reason.",
			readsAs: "STRENGTH",
		},
		{ key: "partly", label: "Partly clear", anchor: "It names the change or gives a reason." },
		{
			key: "unclear",
			label: "Unclear",
			anchor: "It names no change and gives no reason.",
			readsAs: "NEEDS_WORK",
		},
	],
};

/** A category: alternatives without an order. */
export const requestAnswered: Criterion = {
	key: "request-answered",
	question: "What happened to the request?",
	appliesWhen: "The comment asks for a change.",
	subject: "COMMENT",
	expectedOf: "The author of the pull request",
	basis: {
		kind: "PASSAGE",
		text: "Answer each request of a reviewer before you merge: do it, decline it with a reason, or open an issue for it.",
		source: "Engineering handbook · Code review",
	},
	form: "CATEGORY",
	options: [
		{ key: "done", label: "Done", anchor: "A later commit makes the change.", readsAs: "STRENGTH" },
		{
			key: "declined",
			label: "Declined with a reason",
			anchor: "The author answers why the change is not made.",
			readsAs: "STRENGTH",
		},
		{ key: "postponed", label: "Postponed", anchor: "An issue holds the request." },
		{
			key: "none",
			label: "No answer",
			anchor: "No commit, reply or issue takes up the request.",
			readsAs: "NEEDS_WORK",
		},
	],
};

/** A decision: an explicit requirement. */
export const namesIssue: Criterion = {
	key: "names-issue",
	question: "Does the pull request name its issue?",
	subject: "PULL_REQUEST",
	expectedOf: "The author of the pull request",
	basis: {
		kind: "PRACTICE",
		name: "Link the change to its issue",
		text: "The description names the issue that the change closes.",
	},
	form: "DECISION",
	options: [
		{
			key: "met",
			label: "Met",
			anchor: "The description or the branch names an issue of this project.",
			readsAs: "STRENGTH",
		},
		{ key: "not-met", label: "Not met", anchor: "No issue is named.", readsAs: "NEEDS_WORK" },
	],
};

/** A measurement: a quantity with its unit and how it is counted. */
export const openThreads: Criterion = {
	key: "open-threads",
	question: "How many review threads were open at the merge?",
	appliesWhen: "The pull request is merged.",
	subject: "PULL_REQUEST",
	expectedOf: "The person who merged the pull request",
	basis: { kind: "WORK" },
	form: "MEASUREMENT",
	unit: "threads",
	method: "Counted from the review threads that GitHub reports as unresolved at the merge commit.",
};

export const untestedLines: Criterion = {
	key: "untested-lines",
	question: "How many changed lines does no test run?",
	subject: "FILE",

	basis: {
		kind: "PRACTICE",
		name: "Test what you change",
		text: "A change to behavior comes with a test that fails without it.",
	},
	form: "MEASUREMENT",
	unit: "lines",
	method: "Read from the coverage report of the last pipeline on the head commit.",
};

const check = (
	line: number,
	id: string,
	label: string,
	by: NonNullable<WorkflowNode["by"]>,
	criteria: string[],
	secondLook = false,
): WorkflowNode => ({ kind: "check", line, id, label, by, criteria, secondLook, body: [] });
const step = (line: number, kind: "sources" | "subjects", id: string, label: string) =>
	({ kind, line, id, label, body: [] }) satisfies WorkflowNode;

export const reviewComments: PictureWorkflow = {
	key: "review-comments",
	name: "Review comments",
	version: 4,
	when: ["A review is submitted on a pull request.", "A pull request is merged."],
	reads: [
		{ key: "discussion", name: "Review comments", required: true },
		{ key: "commits", name: "Commits", required: true },
		{ key: "change", name: "Changed lines", required: false },
	],
	criteria: [commentClarity, requestAnswered],
	steps: [
		step(8, "sources", "sources", "Read sources"),
		step(9, "subjects", "comments", "Find the review comments"),
		check(
			11,
			"read-comments",
			"Read each comment and what followed",
			"MODEL",
			["comment-clarity", "request-answered"],
			true,
		),
	],
};

export const merge: PictureWorkflow = {
	key: "merge",
	name: "Merge",
	version: 2,
	when: ["A pull request is merged."],
	reads: [
		{ key: "record", name: "Pull request details", required: true },
		{ key: "discussion", name: "Review comments", required: false },
		{ key: "coverage", name: "Coverage report", required: false },
	],
	criteria: [namesIssue, openThreads, untestedLines],
	steps: [
		step(6, "sources", "sources", "Read sources"),
		check(8, "issue", "Look for the issue in the description and the branch", "RULE", [
			"names-issue",
		]),
		{
			kind: "branch",
			line: 14,
			label: "merged",
			body: [check(15, "threads", "Count the open threads", "RULE", ["open-threads"])],
			otherwise: [],
		},
		{
			kind: "loop",
			line: 21,
			label: "files",
			body: [check(22, "coverage", "Read the coverage of each file", "TOOL", ["untested-lines"])],
		},
	],
};

/** A finished Review of a merged pull request, with each of the four forms of answer. */
export const finished: ReviewFacts = {
	started: "Casey Park merged the pull request.",
	reads: {
		discussion: {
			state: "finished",
			found: 20,
			read: 16,
			notRead: [{ count: 4, reason: "The limit of 16 comments was reached." }],
		},
		commits: { state: "finished", found: 11, read: 11, notRead: [] },
		change: { state: "finished", notRead: [], read: 6 },
		record: { state: "finished", found: 1, read: 1, notRead: [] },
		coverage: { state: "finished", found: 1, read: 1, notRead: [] },
	},
	criteria: {
		"comment-clarity": {
			state: "finished",
			found: 20,
			eligible: 18,
			examined: 14,
			notChecked: [{ count: 4, reason: "The comments were not read." }],
			inconclusive: [],
			answers: { clear: 9, partly: 3, unclear: 2 },
		},
		"request-answered": {
			state: "finished",
			found: 20,
			eligible: 18,
			examined: 14,
			notChecked: [{ count: 4, reason: "The comments were not read." }],
			inconclusive: [{ count: 1, reason: "NOT_ENOUGH_EVIDENCE" }],
			answers: { done: 8, declined: 3, postponed: 1, none: 1 },
		},
		"names-issue": {
			state: "finished",
			found: 1,
			eligible: 1,
			examined: 1,
			notChecked: [],
			inconclusive: [],
			answers: { met: 1 },
		},
		"open-threads": {
			state: "finished",
			found: 1,
			eligible: 1,
			examined: 1,
			notChecked: [],
			inconclusive: [],
			measured: [{ value: 1, of: 12 }],
		},
		"untested-lines": {
			state: "finished",
			found: 9,
			eligible: 6,
			examined: 6,
			notChecked: [],
			inconclusive: [],
			measured: [0, 0, 4, 12, 0, 31].map((value) => ({ value })),
		},
	},
	findings: [
		{
			id: "f-1",
			kind: "PROBLEM",
			statement: "Two comments do not say what should change.",
			explains: 2,
		},
		{
			id: "f-2",
			kind: "PROBLEM",
			statement: "A question about retries has no answer.",
			explains: 2,
		},
		{
			id: "f-3",
			kind: "STRENGTH",
			statement: "Three requests are declined with a reason that the reviewer accepted.",
			explains: 3,
		},
	],
};

/** The same Review while it runs: one Workflow reads, one waits, and no Finding is recorded yet. */
export const running: ReviewFacts = {
	started: "Casey Park merged the pull request.",
	reads: {
		discussion: { state: "running", found: 20, read: 9, notRead: [] },
		commits: { state: "finished", found: 11, read: 11, notRead: [] },
		change: { state: "queued", notRead: [] },
		record: { state: "finished", found: 1, read: 1, notRead: [] },
		coverage: { state: "queued", notRead: [] },
	},
	criteria: {
		"comment-clarity": {
			state: "running",
			found: 20,
			eligible: 18,
			examined: 6,
			notChecked: [],
			inconclusive: [],
			answers: { clear: 4, partly: 1, unclear: 1 },
		},
		"request-answered": { state: "queued" },
		"names-issue": {
			state: "finished",
			found: 1,
			eligible: 1,
			examined: 1,
			notChecked: [],
			inconclusive: [],
			answers: { "not-met": 1 },
		},
		"open-threads": { state: "queued" },
		"untested-lines": { state: "queued" },
	},
};

/** A Review in which one read failed, one list has no end and one branch was not taken. */
export const partial: ReviewFacts = {
	started: "Robin Vale submitted a review.",
	reads: {
		discussion: {
			state: "finished",
			read: 40,
			notRead: [{ reason: "GitHub stopped the list after 40 comments." }],
		},
		commits: { state: "finished", found: 11, read: 11, notRead: [] },
		change: { state: "finished", read: 6, notRead: [] },
		record: { state: "finished", found: 1, read: 1, notRead: [] },
		coverage: {
			state: "failed",
			notRead: [{ reason: "The pipeline kept no coverage report." }],
		},
	},
	criteria: {
		"comment-clarity": {
			state: "finished",
			eligible: 31,
			examined: 31,
			notChecked: [],
			inconclusive: [],
			answers: { clear: 24, partly: 7, unclear: 0 },
		},
		"request-answered": {
			state: "failed",
			failure: "The model returned an answer that is not one of the four.",
		},
		"names-issue": {
			state: "finished",
			found: 1,
			eligible: 1,
			examined: 1,
			notChecked: [],
			inconclusive: [],
			answers: { met: 1 },
		},
		"open-threads": { state: "skipped", decision: "The pull request is not merged." },
		"untested-lines": {
			state: "finished",
			found: 9,
			eligible: 6,
			examined: 0,
			notChecked: [{ count: 6, reason: "The coverage report could not be read." }],
			inconclusive: [],
			measured: [],
		},
	},
	findings: [],
};
