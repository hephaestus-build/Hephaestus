import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PublicUsagePage } from "./PublicUsagePage";

const meta = preview.meta({
	component: PublicUsagePage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	argTypes: { back: { control: false } },
	tags: ["page"],
	args: {
		back: <PageBack parent={HOME_BACK_PARENT} />,
		state: {
			status: "ready",
			figures: { workspaces: 40, reviewedPeople: 1234, reviewedWork: 18_412 },
		},
	},
});

/** Three current totals, each with its definition. */
export const Figures = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("40")).toBeVisible();
		await expect(canvas.getByText("1,234")).toBeVisible();
		await expect(canvas.getByText("18,412")).toBeVisible();
	},
});

/** The figures at phone width in dark mode. */
export const FiguresOnAPhone = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("18,412")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** Fewer than 5 developers had their work reviewed, so the server sends no figure. */
export const NotEnoughActivity = meta.story({
	args: { state: { status: "ready", figures: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Not enough activity yet/u)).toBeVisible();
		await expect(canvas.queryByText("Workspaces")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading the figures…");
	},
});

export const Failed = meta.story({
	args: {
		state: { pending: false, status: "error", error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the figures")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledTimes(1);
		}
	},
});

export const Retrying = meta.story({
	args: {
		state: { pending: true, status: "error", error: new Error("Network down"), onRetry: fn() },
	},
});

/** The operator has not turned the page on. */
export const Unavailable = meta.story({
	args: { state: { status: "unavailable" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This server does not publish its figures.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to Home" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Read the privacy notice" })).toBeVisible();
	},
});
