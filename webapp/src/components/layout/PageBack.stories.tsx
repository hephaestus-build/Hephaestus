import { Router } from "@tanstack/react-router";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageBack } from "./PageBack";

const meta = preview.meta({
	component: PageBack,
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: { parent: { path: "/", name: "Practice profile" } },
});

export const NamedParent = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Back to Practice profile" })).toBeVisible();
	},
});

export const HistoryBack = meta.story({
	play: async ({ canvas, loaded, userEvent }) => {
		const router: unknown = loaded.router;
		if (!(router instanceof Router)) {
			throw new TypeError("The story router loader did not run");
		}
		router.history.push("/?view=conversation");
		await userEvent.click(await canvas.findByRole("button", { name: "Back", exact: true }));
		await expect(
			await canvas.findByRole("button", { name: "Back to Practice profile" }),
		).toBeVisible();
		router.history.forward();
		await expect(await canvas.findByRole("button", { name: "Back", exact: true })).toBeVisible();
	},
});

export const LongParentName = meta.story({
	args: {
		parent: { path: "/", name: "Practice review settings for a workspace with a long name" },
	},
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: expectNoPageOverflow,
});
