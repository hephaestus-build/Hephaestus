import { expect } from "storybook/test";

import preview from "#.storybook/preview";
import type { EvidenceCitation } from "@/api/types.gen";

import { expectNoPageOverflow } from "@/stories/reflow";
import type { CaseResultSummary } from "./review-case-model";
import { QuotedChanges, ReviewComparison } from "./ReviewComparison";

const quote: EvidenceCitation = {
	sourceKind: "scm.pull-request.diff",
	sourcePath: null,
	path: "src/queue.ts",
	side: "NEW",
	startLine: 14,
	endLine: 14,
	commit: null,
	verification: null,
	quote: "return queue.enqueue(request, { signal });",
};
const before: CaseResultSummary = {
	id: "earlier",
	practiceSlug: "review-timeout",
	practiceName: "Check the timeout",
	outcome: "NOT_MET",
	context: { subject: { kind: "person", id: "alex", name: "Alex Rivera" } },
};
const current = { ...before, id: "current", outcome: "MET" } satisfies CaseResultSummary;
const meta = preview.meta({
	component: ReviewComparison,
	args: {
		before: [before],
		after: [current],
		renderQuotes: (prior, latest) => (
			<QuotedChanges
				before={prior === undefined ? [] : [{ ...quote, quote: "return queue.enqueue(request);" }]}
				after={latest === undefined ? [] : [quote]}
			/>
		),
	},
});

export const NowMet = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Now met")).toBeVisible();
		await expect(canvas.getByText("Quoted text changed")).toBeVisible();
	},
});

export const NoResults = meta.story({ args: { before: [], after: [] } });

export const OwnWork = meta.story({
	args: {
		own: true,
		before: [{ ...before, context: undefined }],
		after: [{ ...current, context: undefined }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Now met")).toBeVisible();
	},
});
export const UnknownPeople = meta.story({
	args: {
		before: [{ ...before, context: undefined }],
		after: [{ ...current, context: undefined }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Now met")).toBeNull();
		await expect(canvas.getAllByText("Results can’t be paired")).toHaveLength(2);
	},
});

export const SeveralPractices = meta.story({
	args: {
		before: [before],
		after: [
			current,
			{
				...current,
				id: "new",
				practiceSlug: "describe",
				practiceName: "Explain why the change matters",
			},
		],
		renderQuotes: (prior, latest) => (
			<QuotedChanges
				before={prior === undefined ? [] : [{ ...quote, quote: "return queue.enqueue(request);" }]}
				after={
					latest === "new"
						? [
								{
									...quote,
									sourceKind: "docs.document.core",
									path: "Release plan",
									side: null,
									startLine: null,
									endLine: null,
									quote: "Drop stalled requests.",
								},
							]
						: [quote]
				}
			/>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Explain why/u }));
		await expect(canvas.getByText("Drop stalled requests.")).toBeVisible();
		await expect(canvas.queryByText("return queue.enqueue(request);")).toBeNull();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.queryByText("Drop stalled requests.")).toBeNull();
	},
});
export const OneSubjectUnavailable = meta.story({
	args: { before: [{ ...before, context: undefined }] },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Results can’t be paired")).toHaveLength(2);
		await expect(canvas.queryByText("No previous result")).toBeNull();
	},
});
export const MultipleQuotesOnPhone = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	args: {
		renderQuotes: () => (
			<QuotedChanges
				before={[]}
				after={[quote, { ...quote, quote: "return queue.cancel(request);" }]}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("return queue.enqueue(request, { signal });")).toBeVisible();
		await expect(canvas.getByText("return queue.cancel(request);")).toBeVisible();
		await expectNoPageOverflow();
	},
});
