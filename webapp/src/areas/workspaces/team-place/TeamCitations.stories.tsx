import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { CITATIONS, UNAVAILABLE_CITATION } from "./fixtures";
import { TeamCitations } from "./TeamCitations";

const meta = preview.meta({
	component: TeamCitations,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { citations: CITATIONS, anchorLink: () => <a href="#version-1" /> },
});

/** Each cited place opens in its reviewed version. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")).toHaveLength(2);
	},
});

/** Without a link to give, each place is named and opens nothing. */
export const NotLinked = meta.story({
	args: { anchorLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Students × Define")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** No citations: nothing renders, not an empty heading. */
export const Empty = meta.story({
	args: { citations: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("group", { name: "Cited in the work" })).toBeNull();
	},
});

/** A place whose source is gone: no label and no link. */
export const SourceGone = meta.story({
	args: { citations: [UNAVAILABLE_CITATION] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No longer available")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** The server names no place for an available citation: the work is still there, so nothing says that it is gone. */
export const WithoutPlace = meta.story({
	args: { citations: [{ observationId: UNAVAILABLE_CITATION.observationId, available: true }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("An observation, without a named place")).toBeVisible();
		await expect(canvas.queryByText("No longer available")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** A long label wraps at the reflow width. */
export const LongLabel = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		citations: CITATIONS.slice(0, 1).map((citation) => ({
			...citation,
			anchor: citation.anchor && {
				...citation.anchor,
				label:
					"Returning students who study part time × Prototype and test with the second user group",
			},
		})),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Returning students/u })).toBeVisible();
	},
});
