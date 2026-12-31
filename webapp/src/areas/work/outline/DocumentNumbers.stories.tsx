import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { month, now, period } from "@/stories/outline-documents";
import { DocumentNumbers } from "./DocumentNumbers";

const meta = preview.meta({
	component: DocumentNumbers,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", period, now },
		span: month,
		previous: "the previous 30 days",
		listLink: (query) => <a href={`?${query}`} />,
	},
});

/** What changed in the period, beside what waits and what went quiet as of today. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("4 more than the previous 30 days")).toBeVisible();
		const [unresolved] = canvas.getAllByRole("link", { name: "4" });
		await expect(unresolved).toHaveAttribute("href", "?unresolved=true");
	},
});

/** All of the history has no days to draw and no period before it. */
export const AllTime = meta.story({
	args: {
		span: undefined,
		previous: undefined,
		state: {
			status: "ready",
			period: { ...period, documents: { count: 26, query: "" } },
			now,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/than the previous/u)).not.toBeInTheDocument();
	},
});

/** The filter asks for documents without an unresolved comment, so their number is not known. */
export const UnresolvedNotKnown = meta.story({
	args: {
		state: {
			status: "ready",
			period,
			now: {
				...now,
				unresolved: undefined,
				collections: now.collections.map((row) => ({ ...row, unresolved: undefined })),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Unresolved comments")).toHaveLength(1);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** At 320 CSS pixels the numbers stack, and the table scrolls in its own box. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
