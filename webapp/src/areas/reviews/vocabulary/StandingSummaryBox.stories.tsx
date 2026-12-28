import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { StandingSummaryBox } from "./StandingSummaryBox";

const counts = { DEVELOPING: 2, MIXED: 3, STRENGTH: 6, NOT_OBSERVED: 1 };

const meta = preview.meta({
	component: StandingSummaryBox,
	parameters: { layout: "centered" },
	args: {
		label: "12 practices in 4 groups",
		counts,
	},
});

/** The ring, what it stands for, and one line per standing present, in the ring's own order. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const legend = canvas.getByRole("list", { name: "Practices by standing" });
		await expect(
			within(legend)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["2Needs attention", "3Mixed feedback", "6Going well", "1No standing yet"]);
	},
});

/**
 * Across the page, as the practice profile's header lays it: the legend on one line that wraps,
 * and what the summary leads to at the end.
 */
export const Fill = meta.story({
	parameters: { layout: "padded" },
	args: {
		layout: "fill",
		children: <span className="text-sm font-medium">See all practice groups</span>,
	},
});

/**
 * Nothing counted yet: the ring is its hairline track and there is no legend, since an empty one
 * would claim a count of nothing.
 */
export const NothingCounted = meta.story({
	args: {
		label: "No practices in this group",
		counts: {},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/**
 * Loading: skeletons stand in for the ring, the label and the legend. The counts are not shown at
 * all rather than shown as zero, which would be a claim about the practices.
 */
export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("12 practices in 4 groups")).toBeNull();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Filterable = meta.story({
	args: { filter: { selected: "MIXED", onSelect: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("12 practices in 4 groups")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Mixed/u })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
	},
});
