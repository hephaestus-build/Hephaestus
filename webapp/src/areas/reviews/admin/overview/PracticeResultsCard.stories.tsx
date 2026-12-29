import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import type { PracticeResultsRow } from "./practice-results";
import { PracticeResultsCard } from "./PracticeResultsCard";

const row = (name: string, more: Partial<PracticeResultsRow>): PracticeResultsRow => ({
	slug: name.toLowerCase().replaceAll(" ", "-"),
	name,
	now: { notMet: 0, decided: 0 },
	before: { notMet: 0, decided: 0 },
	undecided: 0,
	markedIncorrect: 0,
	suspect: false,
	...more,
});

const meta = preview.meta({
	component: PracticeResultsCard,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		link: <a href="#results" />,
		scope: { liveOnly: true },
		periodName: "Last 30 days",
		previousName: "Before",
		results: { met: 31, notMet: 24, doesNotApply: 5, couldNotDetermine: 4 },
		rows: [
			row("Thin controllers", {
				now: { notMet: 4, decided: 18 },
				before: { notMet: 9, decided: 14 },
			}),
			row("Errors carry their context", {
				now: { notMet: 20, decided: 37 },
				markedIncorrect: 12,
				suspect: true,
			}),
			row("Link the issue", { undecided: 9 }),
			row("Make each migration reversible", {}),
		],
	},
});

/** A practice whose results decide nothing says so, which is not the same as no results. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Link the issue/u })).toHaveTextContent(
			"None met or not met",
		);
		await expect(
			canvas.getByRole("link", { name: /^Make each migration reversible/u }),
		).toHaveTextContent("No results");
	},
});

/** The server withholds counts that could point at one person. A gap is never drawn as zero. */
export const Withheld = meta.story({
	args: { results: null, rows: [row("Thin controllers", { now: null, before: null })] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Thin controllers/u })).toHaveTextContent(
			"Not shown",
		);
	},
});
