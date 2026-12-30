import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { WORK_LOG } from "@/stories/activity-story-data";
import { atlasWeek } from "@/stories/atlas-activity";
import { withStandardPage } from "@/stories/decorators";
import { HeldCopy } from "@/stories/held-copy";
import { daysBefore } from "@/stories/story-clock";

import { CopyWorkAction } from "./CopyWorkAction";
import { sourceActivityMarkdown, workLogMarkdown } from "./work-log-markdown";

const copyOf = (completeRepositories: number) =>
	workLogMarkdown(WORK_LOG, {
		title: "Activity, 26 September – 24 December 2026",
		people: false,
		timeZone: "Europe/Berlin",
		coverage: { since: daysBefore(400), completeRepositories, totalRepositories: 4 },
	});

const complete = copyOf(4);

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
		await expect(panel.getByText(/Days are in Europe\/Berlin time/u)).toBeVisible();
		await expect(panel.queryByText(/work can be missing/u)).not.toBeInTheDocument();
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

/** The text itself says what is missing, so the reader of a pasted copy knows it too. */
export const HistoryIncomplete = meta.story({
	args: { state: { status: "ready", copy: copyOf(3) } },
	play: async () => {
		const panel = await dialog();
		await expect(
			panel.getByText(/The history of 1 of 4 repositories is not complete yet/u),
		).toBeVisible();
	},
});

/** Above the server's limit nothing is copied: a part of the range would read as all of it. */
export const TooLong = meta.story({
	args: { state: { status: "tooLong" } },
	play: async () => {
		const panel = await dialog();
		await expect(panel.getByText(/Choose a shorter period/u)).toBeVisible();
		await expect(panel.queryByRole("button", { name: /^Copy/u })).not.toBeInTheDocument();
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
	args: { state: { status: "ready", copy: { ...complete, count: 0 } } },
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

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = await dialog();
		await expect(panel.getByRole("button", { name: /^Copy/u })).toBeVisible();
	},
});

const firstPage = sourceActivityMarkdown(
	{
		content: Array.from({ length: 50 }, (_, index) => {
			const item = atlasWeek.sourceItems[0];
			if (!item) {
				throw new Error("Missing Slack thread");
			}
			return {
				...item,
				itemId: String(index),
				reference: {
					...item.reference,
					id: String(index),
					title: `Offline map for trail ${index + 1}`,
				},
				omitted: index === 0 ? 1 : 0,
			};
		}),
		nextCursor: "earlier",
	},
	{ title: "Activity, 7–13 December 2026", people: true, timeZone: "UTC" },
);

export const FirstPage = meta.story({
	args: { state: { status: "ready", copy: firstPage } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, userEvent }) => {
		const panel = await dialog();
		await expect(panel.getByLabelText("Text to copy")).toHaveTextContent("First 50 items");
		await expect(panel.getByLabelText("Text to copy")).toHaveTextContent("1 event omitted");
		await userEvent.click(panel.getByRole("button", { name: "Copy first 50 items" }));
		await expect(args.onCopy).toHaveBeenCalledWith(firstPage);
	},
});
