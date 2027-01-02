import { expect, fn } from "storybook/test";
import type { FigmaPart } from "@/api/types.gen";

import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import { FilePage } from "./FilePage";

const pages: FigmaPart[] = [
	{
		partType: "node",
		partKey: "6:7",
		format: "TEXT",
		content: "Save a card",
		fields: { type: "FRAME" },
	},
	{
		partType: "node",
		partKey: "6:9",
		format: "TEXT",
		content: "Pay with a saved card",
		fields: { type: "FRAME" },
	},
];

const meta = preview.meta({
	component: FilePage,
	parameters: { layout: "padded" },
	args: {
		reference: exampleReference({
			provider: "FIGMA",
			kind: "figma.file",
			id: "checkout",
			title: "Checkout",
		}),
		level: 2,
		nodes: pages,
		tab: "design",
		onTabChange: fn(),
		state: { status: "ready", parts: pages },
		partLink: (anchor) => <a href={`#${anchor}`} />,
	},
});

/** The whole file: its title, and its frames as links. */
export const WholeFile = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Checkout");
		await expect(canvas.getByRole("link", { name: /Save a card/u })).toHaveAttribute(
			"href",
			"#frame:6:7",
		);
		await expect(canvas.getByRole("button", { name: "Pages" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "File comments" }));
		await expect(args.onTabChange).toHaveBeenCalledWith("comments");
	},
});

/** One frame of an older version. The links in it stay in that version. */
export const FrameOfVersion = meta.story({
	args: { node: "6:7", version: "41" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Save a card");
		await expect(canvas.getByRole("button", { name: "Frame" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Pay with a saved card/u })).toHaveAttribute(
			"href",
			"#frame:6:9@41",
		);
	},
});

/** The chosen tab loads, and the name of the file stays. */
export const LoadingComments = meta.story({
	args: { tab: "comments", state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Checkout");
		await expect(canvas.getByRole("button", { name: "File comments" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
	},
});

export const Failed = meta.story({
	args: {
		tab: "versions",
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});
