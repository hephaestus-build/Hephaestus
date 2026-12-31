import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { HeldCopy } from "@/stories/held-copy";
import { workPage } from "@/stories/work-groups";

import { CopyWorkAction } from "./CopyWorkAction";
import { workCopy } from "./work-copy";

const heading = { title: "Activity · Atlas, 7–13 December 2026", people: true };
const complete = workCopy(workPage(), heading);
const firstItems = workCopy(workPage("next"), heading);

const meta = preview.meta({
	component: CopyWorkAction,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen", docs: isolatedDocs },
	args: {
		open: true,
		onOpenChange: fn(),
		onCopy: fn(),
		state: { status: "ready", copy: complete },
	},
});

const dialog = async () => within(await screen.findByRole("dialog", { name: "Copy as text" }));

export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const panel = await dialog();
		await expect(panel.getByLabelText("Text to copy").textContent).toBe(complete.text);
		await userEvent.click(panel.getByRole("button", { name: `Copy ${complete.count} items` }));
		await expect(args.onCopy).toHaveBeenCalledWith(complete);
	},
});

export const Closed = meta.story({
	args: { open: false },
	render: (args) => <HeldCopy copy={args}>{(held) => <CopyWorkAction {...held} />}</HeldCopy>,
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy as text" }));
		await expect(args.onOpenChange).toHaveBeenCalledWith(true);
		await dialog();
	},
});

/** More work matches than one copy holds. The button and the text both say so. */
export const FirstItems = meta.story({
	args: { state: { status: "ready", copy: firstItems } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, userEvent }) => {
		const panel = await dialog();
		await expect(panel.getByLabelText("Text to copy")).toHaveTextContent(
			"More work matches than this list shows.",
		);
		await userEvent.click(
			panel.getByRole("button", { name: `Copy first ${firstItems.count} items` }),
		);
		await expect(args.onCopy).toHaveBeenCalledWith(firstItems);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async () => {
		const panel = await dialog();
		await panel.findByText("Loading the text…");
		await expect(panel.queryByRole("button", { name: /^Copy/u })).not.toBeInTheDocument();
	},
});

/** The work left the range between the page and the dialog. */
export const Empty = meta.story({
	args: { state: { status: "ready", copy: workCopy({ content: [] }, heading) } },
	play: async () => {
		const panel = await dialog();
		await expect(panel.getByText("No activity in this period.")).toBeVisible();
		await expect(panel.queryByRole("button", { name: /^Copy/u })).not.toBeInTheDocument();
	},
});

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
	play: async () => {
		const panel = await dialog();
		await expect(panel.getByText("We could not load the text")).toBeVisible();
		await expect(panel.queryByRole("button", { name: /^Copy/u })).not.toBeInTheDocument();
	},
});
