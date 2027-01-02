import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewItem } from "@/mocks/fixtures/review-items";

import { expectNoPageOverflow } from "@/stories/reflow";

import { ReviewSelectionBar } from "./ReviewSelectionBar";

/**
 * The record every tab is narrowed to, above them all. It is named by its record, never by its id.
 * Which tab narrows to what is the route's business, proved by its tests.
 */
const meta = preview.meta({
	component: ReviewSelectionBar,
	parameters: { layout: "padded", chromatic: { viewports: [320, 1440] } },
	args: {
		kind: "review",
		name: {
			status: "ready",
			name: "Review of Hephaestus#1423 · 5 October, 2:02 pm",
			reference: reviewItem.reference,
			time: "5 October, 2:02 pm",
		},
		onClear: fn(),
	},
});

export const Review = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByText("Hephaestus#1423");
		await userEvent.click(
			canvas.getByRole("button", {
				name: "Stop tracking (Review of Hephaestus#1423 · 5 October, 2:02 pm)",
			}),
		);
		await expect(args.onClear).toHaveBeenCalledOnce();
	},
});

/** A piece of work is named the way its provider writes it, with its title. No review read it yet. */
export const Item = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		kind: "item",
		name: {
			status: "ready",
			name: "Cache the workspace member lookup on the review path #1423 · hephaestus-build/Hephaestus · GitHub",
			reference: reviewItem.reference,
		},
	},
	play: async ({ canvas }) => {
		const title = canvas.getByText("Cache the workspace member lookup on the review path");
		await expect(title.closest("a")).toHaveAttribute("href", reviewItem.reference.url);
		await expectNoPageOverflow();
	},
});

/** Until the record is read, the name is a placeholder. */
export const Loading = meta.story({
	args: { kind: "item", name: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: "Stop tracking (a piece of work)" });
	},
});

/** A record that could not be read is still a selection the reader can see and clear. */
export const NotRead = meta.story({
	args: {
		kind: "feedback",
		name: { status: "error", pending: false, error: new Error("Not found"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		canvas.getByText("a piece of feedback");
		canvas.getByRole("button", { name: "Stop tracking (a piece of feedback)" });
	},
});

/** A long name truncates inside the chip rather than pushing the page sideways at 320px. */
export const Reflow = meta.story({
	args: {
		kind: "feedback",
		name: {
			status: "ready",
			name: "The description says what changed but not why, and it does not say how the change was tested or which part of the system it touches",
		},
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		canvas.getByRole("group", { name: "Selection" });
		await expectNoPageOverflow();
	},
});
