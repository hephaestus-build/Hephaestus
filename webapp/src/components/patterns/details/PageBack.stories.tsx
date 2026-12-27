import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageBack, PageBackLink } from "./PageBack";

const meta = preview.meta({
	component: PageBack,
	subcomponents: { PageBackLink },
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: { parent: { path: "/", name: "Practice profile" } },
});

export const NamedParent = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Back to Practice profile" })).toBeVisible();
	},
});

export const HistoryBack = meta.story({
	parameters: { router: { previousUrl: "/", initialUrl: "/?view=conversation" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Back$/u }));
		await expect(
			await canvas.findByRole("link", { name: "Back to Practice profile" }),
		).toBeVisible();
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
