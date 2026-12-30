import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ResultCount } from "./ResultCount";

const meta = preview.meta({
	component: ResultCount,
	args: { total: 1280, noun: ["document", "documents"] },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("1,280 documents.");
	},
});

export const OneMatch = meta.story({
	args: { total: 1, hasFilter: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("1 document matches your filters.");
	},
});

export const NoMatches = meta.story({
	args: { total: 0, hasFilter: true },
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("0 documents match your filters.");
	},
});

/** Until the server reports a total, leave the count out. */
export const Unknown = meta.story({
	args: { total: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("status")).toBeNull();
	},
});
