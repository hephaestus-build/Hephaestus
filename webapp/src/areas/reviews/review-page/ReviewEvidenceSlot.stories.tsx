import { expect } from "storybook/test";

import preview from "#.storybook/preview";
import { seminarCourse, story, studioCourse } from "#screenshot-story";
import type { EvidenceCitation, ItemRef } from "@/api/types.gen";

import { ReviewEvidenceSlot } from "./ReviewEvidenceSlot";

const citation: EvidenceCitation = {
	commit: null,
	startLine: null,
	endLine: null,
	path: null,
	side: null,
	sourcePath: null,
	sourceKind: "docs.document.core",
	quote: null,
	verification: null,
};

function reviewedWork(item: Omit<ItemRef, "removedAt">): ItemRef {
	return { ...item, removedAt: undefined };
}

const meta = preview.meta({
	component: ReviewEvidenceSlot,
	args: {
		work: reviewedWork(story.work.paging),
		summary: "The review record gives a place in the work.",
		citations: [],
	},
	parameters: { chromatic: { viewports: [390, 1024] } },
});

export const Code = meta.story({
	args: {
		citations: [
			{
				...citation,
				sourceKind: "scm.pull-request.diff",
				path: "src/dashboard.ts",
				startLine: 14,
				endLine: 15,
				side: "NEW",
				quote: "const next = cursor + pageSize;\nreturn rows.slice(cursor, next);",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("src/dashboard.ts · After")).toBeVisible();
		await expect(canvas.getByText("return rows.slice(cursor, next);")).toBeVisible();
	},
});

export const SeparateCodePassages = meta.story({
	args: {
		citations: [
			{
				...citation,
				sourceKind: "scm.pull-request.diff",
				path: "src/dashboard.ts",
				startLine: 14,
				endLine: 14,
				side: "NEW",
				quote: "const next = cursor + pageSize;",
			},
			{
				...citation,
				sourceKind: "scm.pull-request.diff",
				path: "src/dashboard.ts",
				startLine: 28,
				endLine: 28,
				side: "NEW",
				quote: "return rows.slice(cursor, next);",
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("src/dashboard.ts:14")).toBeVisible();
		await expect(canvas.getByLabelText("src/dashboard.ts:28")).toBeVisible();
	},
});

export const ContextAroundRemovedLines = meta.story({
	args: {
		citations: [
			{
				...citation,
				sourceKind: "scm.pull-request.diff",
				path: "src/queue.ts",
				startLine: 14,
				endLine: 14,
				side: "OLD",
				quote: "return retryQueue.enqueue(request);",
			},
		],
		placeFacts: [
			{
				path: "src/queue.ts",
				line: 14,
				endLine: 14,
				source: "scm.pull-request.diff",
				change: "removed",
				quote: "return retryQueue.enqueue(request);",
				context: {
					startLine: 13,
					lines: [
						"export function retry(request: Request) {",
						"return retryQueue.enqueue(request);",
						"}",
					],
				},
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("export function retry(request: Request) {")).toBeVisible();
		await expect(
			canvas
				.getByText("return retryQueue.enqueue(request);")
				.closest('[data-slot="code-block-line"]'),
		).toHaveAttribute("data-variant", "highlighted");
	},
});

export const Board = meta.story({
	args: {
		work: reviewedWork(studioCourse.work[0].item),
		summary: "The first screen gives readers a way into the library.",
		anchors: [
			{
				elementId: "help",
				label: "Getting help",
			},
		],
		citations: [
			{
				...citation,
				sourceKind: "design.board.core",
				path: "Arrival → Getting help",
				quote: "Find a book",
			},
		],
	},
});

const sample = "The study compares noise at the start of the school day.";
const method = {
	source: "docs.document.core",
	path: "Method → Sample",
	line: 2,
	endLine: 2,
	quote: sample,
	context: {
		startLine: 1,
		lines: ["We selected three schools.", sample, "We took one reading per classroom."],
	},
};
export const Document = meta.story({
	args: {
		work: reviewedWork(seminarCourse.work[0].item),
		citations: [{ ...citation, path: method.path, quote: sample }],
		placeFacts: [method],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We selected three schools.")).toBeVisible();
		await expect(canvas.getByText(sample).tagName).toBe("MARK");
	},
});

export const EarlierRevision = meta.story({
	args: {
		work: reviewedWork(seminarCourse.work[0].item),
		citations: [{ ...citation, path: method.path, quote: "We measured classroom noise." }],
		placeFacts: [method],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We measured classroom noise.")).toBeVisible();
		await expect(canvas.queryByText(sample)).not.toBeInTheDocument();
	},
});

const question = "Who will check the alerts before we open this to everyone?";
export const Conversation = meta.story({
	args: {
		work: reviewedWork(story.otherWork.question),
		citations: [
			{
				...citation,
				sourceKind: "slack.conversation.thread",
				path: "Launch checks",
				quote: question,
			},
		],
		placeFacts: [
			{
				source: "slack.conversation.thread",
				path: "Launch checks",
				line: 2,
				endLine: 2,
				quote: question,
				context: {
					startLine: 1,
					lines: [
						"The release candidate is ready.",
						question,
						"I can check the dashboard this afternoon.",
					],
				},
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(question).tagName).toBe("MARK");
		await expect(canvas.getByText("The release candidate is ready.")).toBeVisible();
	},
});

export const Issue = meta.story({
	args: {
		work: reviewedWork(story.otherWork.timeouts),
		citations: [
			{
				...citation,
				sourceKind: "scm.issue.core",
				quote: "The importer stops after the second retry.",
			},
		],
	},
});

export const OpenQuestion = meta.story({
	args: {
		work: reviewedWork(story.work.paging),
		summary: "The review could not tell how the caller gets the result for the next page.",
		reason: "The test run would show whether the caller receives a second page.",
	},
});

export const Hidden = meta.story({
	args: { hidden: true },
});
