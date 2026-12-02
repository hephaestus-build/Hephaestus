import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PEOPLE, spanOf } from "@/stories/activity-story-data";
import { withProvider } from "@/stories/decorators";

import { weekStarts } from "./activity-tally";
import { ActivitySparkline } from "./ActivitySparkline";

const meta = preview.meta({
	component: ActivitySparkline,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { weeks: PEOPLE[0]?.weeks ?? [], span: spanOf("90d") },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img")).toHaveAccessibleName(
			/^Busiest week: \d+ contributions?$/u,
		);
	},
});

/** A quiet period draws a flat line at zero and says so. */
export const Empty = meta.story({
	args: { weeks: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "No contributions" })).toBeVisible();
	},
});

const YEAR = spanOf("1y");

/** A year of weeks still fits the cell: the line takes every week. */
export const Year = meta.story({
	args: {
		span: YEAR,
		weeks: weekStarts(YEAR.from, YEAR.to)
			.slice(10, 12)
			.map((start) => ({ start, contributions: 4 })),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Busiest week: 4 contributions" })).toBeVisible();
	},
});

/** The line takes the provider's accent: GitLab's, here. */
export const GitLab = meta.story({ decorators: [withProvider("GITLAB")] });

export const Dark = meta.story({ globals: { theme: "dark" } });
