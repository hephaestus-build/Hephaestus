import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Badge } from "@/components/ui/badge";

import { MetaRow } from "./MetaRow";

const meta = preview.meta({
	component: MetaRow,
	parameters: { layout: "padded" },
	args: {
		captions: ["Pull or merge request", "Follows the workspace default"],
		badges: <Badge variant="secondary">Review before sending</Badge>,
	},
});

export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Pull or merge request")).toBeVisible();
		// The separator is decoration: it must not reach a screen reader as a word.
		await expect(canvasElement.querySelector("[data-dot-separator]")).toHaveAttribute(
			"aria-hidden",
			"true",
		);
	},
});

/** One caption needs no separator. */
export const SingleCaption = meta.story({
	args: { captions: ["Issue"] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("·")).not.toBeInTheDocument();
	},
});

export const BadgesOnly = meta.story({
	args: { captions: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review before sending")).toBeVisible();
	},
});

export const Crowded = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const first = canvas.getByText("Pull or merge request").getBoundingClientRect();
		const range = document.createRange();
		const caption = canvas.getByText("Follows the workspace default");
		range.selectNodeContents(caption.lastChild ?? caption);
		const next = range.getBoundingClientRect();
		await expect(next.top).toBeGreaterThan(first.top);
		await expect(next.left).toBeCloseTo(first.left, 0);
	},
	args: {
		badges: (
			<>
				<Badge variant="secondary">Review before sending</Badge>
				<Badge variant="warning">Cannot review this yet</Badge>
				<Badge variant="outline">Catalog changed, yours did not</Badge>
			</>
		),
	},
});

export const DarkMode = meta.story({ globals: { theme: "dark" } });
