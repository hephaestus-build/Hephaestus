import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PracticeStandingSummary } from "./PracticeStandingSummary";

/** The ring's legend. */
const LEGEND = "Practices by standing";

const meta = preview.meta({
	component: PracticeStandingSummary,
	parameters: { layout: "padded" },
	args: {
		counts: { STRENGTH: 7, MIXED: 3, DEVELOPING: 2, NO_OPPORTUNITY: 1, NOT_OBSERVED: 3 },
		practiceCount: 16,
		groupCount: 5,
		loading: false,
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("16 practices in 5 groups")).toBeVisible();

		// Every standing with a count is listed, in the registry's order: what needs attention first,
		// the same order the ring draws its arcs and the tables sort by.
		const items = within(canvas.getByRole("list", { name: LEGEND })).getAllByRole("listitem");
		await expect(items.map((item) => item.textContent)).toEqual([
			"2Needs attention",
			"3Mixed",
			"7Going well",
			// "Nothing to report yet" and "Not reviewed" count as one.
			"4No standing yet",
		]);

		// One destination, and the card is all of it: the words are the keyboard path and their
		// pseudo-element covers the card for the pointer. The level it opens is an address.
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toHaveAttribute(
			"href",
			expect.stringContaining("practice-groups:all"),
		);
	},
});

/** A standing at zero drops out of the legend rather than reading "0 Needs attention". */
export const SomeStandingsAbsent = meta.story({
	args: {
		counts: { STRENGTH: 9, MIXED: 0, DEVELOPING: 0, NO_OPPORTUNITY: 0, NOT_OBSERVED: 7 },
	},
	play: async ({ canvas }) => {
		const legend = canvas.getByRole("list", { name: LEGEND });
		await expect(within(legend).getAllByRole("listitem")).toHaveLength(2);
		await expect(within(legend).queryByText("Needs attention")).toBeNull();
	},
});

export const NothingReviewedYet = meta.story({
	args: { counts: { STRENGTH: 0, MIXED: 0, DEVELOPING: 0, NO_OPPORTUNITY: 0, NOT_OBSERVED: 16 } },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("list", { name: LEGEND }))
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toEqual(["16No standing yet"]);
	},
});

/** A workspace with no practices: the card has nothing to count. */
export const Empty = meta.story({
	args: {
		counts: { STRENGTH: 0, MIXED: 0, DEVELOPING: 0, NO_OPPORTUNITY: 0, NOT_OBSERVED: 0 },
		practiceCount: 0,
		groupCount: 0,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No practices set up yet")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: LEGEND })).toBeNull();
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toBeVisible();
	},
});

/** The destination stands while the counts load, and no count is shown as zero in the meantime. */
export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("16 practices in 5 groups")).toBeNull();
		await expect(canvas.queryByRole("list", { name: LEGEND })).toBeNull();
		await expect(canvas.getByRole("link", { name: "See all practice groups" })).toBeVisible();
	},
});

/** The ring says what it counts beside it, and reaches the (i) over the link that covers the box. */
export const ExplainsTheRing = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "About your standing" }));
		const panel = within(await settledPopup());
		await expect(panel.getByText(/It is not a grade\./u)).toBeVisible();
		await expect(panel.getByText(/Gray means no standing yet/u)).toBeVisible();
		await expect(
			panel.getByText(/A practice group brings related practices together/u),
		).toBeVisible();
	},
});

/** The five standings at 320 px: the legend wraps and the destination takes the row under it. */
export const MobileReflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
