import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { Problem, ProblemSummary } from "@/api/types.gen";
import { reviewResultDetail } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { ResultEvidence } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { expectNoPageOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { ProblemList } from "./ProblemList";

const { problems } = reviewResultDetail;
const [first] = problems;
if (first === undefined) {
	throw new Error("The result fixture must record a problem");
}

const summaries: ProblemSummary[] = problems.map(({ id, severity, summary }) => ({
	id,
	severity,
	summary,
}));

/** As the server sends a problem whose sources the reader may not see. */
const hidden: Problem[] = problems.map((problem) => ({
	...problem,
	summary: "Evidence hidden",
	explanation: null,
	citations: [],
	basis: null,
	nextStep: null,
}));

/** The list's own items: an evidence view nests lists of its own. */
function problemItems(canvas: {
	getByRole: (role: "list", options: { name: string }) => HTMLElement;
}) {
	return [...canvas.getByRole("list", { name: "Problems" }).children];
}

const meta = preview.meta({
	component: ProblemList,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [320, 768, 1440] },
	},
	args: {
		problems,
		evidence: (problem: Problem, note) => (
			<ResultEvidence citations={problem.citations}>{note}</ResultEvidence>
		),
	},
});

/** The operator's result sheet: each problem in full, in recorded order, with its evidence. */
export const Full = meta.story({
	play: async ({ canvas }) => {
		const items = problemItems(canvas);
		await expect(items).toHaveLength(problems.length);
		await expect(items[0]).toHaveTextContent(SEVERITY_DEFS[first.severity].label);
		await expect(items[0]).toHaveTextContent(first.summary.trim());
		const place = canvas.getByText(/ReviewQueryService\.java:116–119$/u);
		const reason = canvas.getByText("findVisible", { selector: "code" });
		await expect(precedes(place, reason)).toBe(true);
		await expect(precedes(reason, canvas.getByText(/Fetch the row first/u))).toBe(true);
		await expectNoPageOverflow();
	},
});

const readDetail = fn(() => null);

/** A list read sends severity and summary only, so the card has no evidence and no next step. */
export const SummariesOnly = meta.story({
	args: { problems: summaries, followUp: readDetail },
	play: async ({ canvas }) => {
		const items = problemItems(canvas);
		await expect(items).toHaveLength(summaries.length);
		await expect(readDetail).not.toHaveBeenCalled();
		await expect(canvas.queryByText("Next step")).toBeNull();
	},
});

/** Hidden evidence keeps each problem and its severity, and says that the rest is hidden. */
export const EvidenceHidden = meta.story({
	args: {
		problems: hidden,
		evidence: (problem: Problem) => <ResultEvidence citations={problem.citations} hidden />,
	},
	play: async ({ canvas }) => {
		const items = problemItems(canvas);
		await expect(items).toHaveLength(hidden.length);
		await expect(canvas.getAllByText("Evidence hidden")).toHaveLength(hidden.length);
	},
});

/** Twenty problems stay one readable column at every width. */
export const Many = meta.story({
	args: {
		problems: Array.from({ length: 20 }, (_, index) => ({
			...first,
			id: `${first.id}-${String(index)}`,
			position: index,
		})),
	},
	play: async ({ canvas }) => {
		await expect(problemItems(canvas)).toHaveLength(20);
		await expectNoPageOverflow();
	},
});
