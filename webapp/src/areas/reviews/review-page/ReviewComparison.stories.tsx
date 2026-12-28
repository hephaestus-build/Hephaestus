import { expect } from "storybook/test";

import preview from "#.storybook/preview";
import type { EvidenceCitation } from "@/api/types.gen";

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
		renderQuotes: () => (
			<QuotedChanges
				before={[{ ...quote, quote: "return queue.enqueue(request);" }]}
				after={[quote]}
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

export const UnknownPeople = meta.story({
	args: {
		before: [{ ...before, context: undefined }],
		after: [{ ...current, context: undefined }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Now met")).toBeNull();
		await expect(canvas.getAllByText("Results cannot be paired")).toHaveLength(2);
	},
});
