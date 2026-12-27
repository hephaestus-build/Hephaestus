import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";

import { SubmittedVersionPage } from "./SubmittedVersionPage";

const retry = fn();

const VERSION = {
	number: 1,
	title: "Journey map",
	submittedAt: hoursBefore(26),
	available: true,
};

const ELEMENTS = [
	{ key: "s1:10:1", text: "Section: Refill journey" },
	{ key: "s1:10:2", text: "Table, 3 rows × 3 columns" },
	{ key: "s1:10:2/1/1", text: "Gains × Use: Refunds arrive the same day" },
	{ key: "s1:10:2/2/1", text: "Wider impact × Use: (empty)" },
	{
		key: "s1:10:3",
		text: "Sticky note: Kiosk staff refill cups\nSticky note: without a queue",
	},
];

const meta = preview.meta({
	component: SubmittedVersionPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		state: { status: "ready", version: VERSION, elements: ELEMENTS, leftOut: [] },
		teamLink: <a href="#team" />,
	},
});

/** What was captured, in the order in which a review reads it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 1" }),
		).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(ELEMENTS.length);
		await expect(canvas.queryByText("Linked place")).toBeNull();
		await expect(canvas.queryByText(/Not in this version/u)).toBeNull();
	},
});

/** Opened from a citation: the page scrolls and moves focus to the cited element, which says that it is the linked place. */
export const Cited = meta.story({
	args: { citedElement: "s1:10:2/2/1" },
	play: async ({ canvas }) => {
		const cited = canvas.getByText("Linked place").closest("[role=listitem]");
		await expect(cited).toHaveTextContent("Wider impact × Use: (empty)");
		await waitFor(async () => expect(cited).toHaveFocus());
	},
});

/** The capture left parts out, so the page says what is not in the version, also for a kind that this build does not know. */
export const PartlyCaptured = meta.story({
	args: {
		state: {
			status: "ready",
			version: VERSION,
			elements: ELEMENTS,
			leftOut: [
				{ code: "IMAGE", count: 1 },
				{ code: "NOT_PLACED", count: 1 },
				{ code: "NOT_CAPTURED", count: 2 },
				{ code: "SOMETHING_NEW", count: 1 },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Not in this version: 1 image, 1 note's place in a table, 2 items that Hephaestus cannot read, and 1 other item.",
			),
		).toBeVisible();
	},
});

/** A changed address can name a place that this version does not have. */
export const CitedPlaceMissing = meta.story({
	args: { citedElement: "s1:99:1" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not find the linked place in this version."),
		).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(ELEMENTS.length);
	},
});

/** Withdrawn, expired or removed: the page does not say which, and it shows nothing of the work. */
export const NoLongerAvailable = meta.story({
	args: {
		citedElement: "s1:10:1",
		state: {
			status: "ready",
			version: { ...VERSION, title: undefined, available: false },
			elements: [],
			leftOut: [],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Version 1" })).toBeVisible();
		await expect(canvas.getByText(/Evidence no longer available/u)).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Submitted version" }),
		).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("offline"),
			pending: false,
			onRetry: retry,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: "Back to the team" })).toBeVisible();
		await expect(canvas.getByText("This version could not load")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

/** A long word of a captured text wraps at 320 px. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			version: VERSION,
			elements: [
				{
					key: "s1:1",
					text: "Sticky note: Orientierungssystem-für-das-Hauptgebäude-und-die-Bibliothek-der-Hochschule",
				},
			],
			leftOut: [],
		},
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
