import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkflowSetting } from "@/api/types.gen";

import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import { PracticeReviewsSection } from "./PracticeReviewsSection";

const practice = { key: "say-who-tests-it", name: "Say who tests it", archived: false };

const own: WorkflowSetting = {
	key: practice.key,
	name: practice.name,
	itemKind: "pull_request",
	on: true,
	events: [{ event: "opened", on: true }],
	practices: [practice],
	madeFrom: practice.key,
	editedByHand: false,
};

const shipped: WorkflowSetting = {
	...own,
	key: "review-ready-work",
	name: "Work that is ready for review",
	madeFrom: undefined,
	practices: [
		practice,
		{ key: "scope-one-change", name: "Keep a change to one thing", archived: false },
		{ key: "explain-the-change", name: "Explain the change", archived: false },
	],
};

const meta = preview.meta({
	component: PracticeReviewsSection,
	parameters: { layout: "padded" },
	args: {
		practiceKey: practice.key,
		state: { status: "ready", workflows: [own] },
		pending: false,
		onCheck: fn(),
		onTurn: fn(),
	},
});

/** Hephaestus reviews one kind of work with the practice. Another kind replaces it at once. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/^Hephaestus checks work against this practice/u)).toBeVisible();
		const check = canvas.getByRole("switch", { name: "Check work against this practice" });
		await expect(check).toBeChecked();
		await expect(canvas.getByText(/The findings are for the author\./u)).toBeVisible();
		await userEvent.click(check);
		await expect(args.onTurn).toHaveBeenCalledWith(own, false);

		await userEvent.click(canvas.getByRole("combobox", { name: "Kind of work" }));
		await userEvent.click(await screen.findByRole("option", { name: "Issues" }));
		await expect(args.onCheck).toHaveBeenCalledWith("issue");
	},
});

/** The page is only for reading until an admin chooses the kind of work. */
export const OnlyForReading = meta.story({
	args: { state: { status: "ready", workflows: [] } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByText("Members read this practice. Hephaestus does not check work against it."),
		).toBeVisible();
		await expect(canvas.queryByRole("switch")).toBeNull();
		const turnOn = canvas.getByRole("button", { name: "Turn on" });
		await expect(turnOn).toBeDisabled();

		await userEvent.click(
			canvas.getByRole("combobox", { name: "Check work against this practice" }),
		);
		await userEvent.click(await screen.findByRole("option", { name: "Designs" }));
		await userEvent.click(turnOn);
		await expect(args.onCheck).toHaveBeenCalledWith("design");
	},
});

/** No new review starts. The kind of work is not a choice while the switch is off. */
export const TurnedOff = meta.story({
	args: {
		state: {
			status: "ready",
			workflows: [{ ...own, on: false, turnedOffAt: minutesBefore(90) }],
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/Earlier answers stay\.$/u)).toBeVisible();
		await expect(canvas.queryByRole("combobox")).toBeNull();
		await userEvent.click(canvas.getByRole("switch", { name: "Check work against this practice" }));
		await expect(args.onTurn).toHaveBeenCalledWith(expect.objectContaining({ on: false }), true);
	},
});

/** An admin changed the questions, so a new text of the practice does not reach them until the admin asks for it. */
export const ChangedByHand = meta.story({
	args: { state: { status: "ready", workflows: [{ ...own, editedByHand: true }] } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Follow the practice" }));
		const question = await screen.findByRole("alertdialog", {
			name: "Follow the text of the practice again?",
		});
		await expect(args.onCheck).not.toHaveBeenCalled();
		await userEvent.click(within(question).getByRole("button", { name: "Follow the practice" }));
		await expect(args.onCheck).toHaveBeenCalledWith("pull_request");
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
	},
});

/** Workflows that Hephaestus brought ask about the practice, so the page makes no second one. */
export const AskedByOtherWorkflows = meta.story({
	args: {
		state: {
			status: "ready",
			workflows: [
				shipped,
				{ ...shipped, key: "merge-ready", name: "Before the merge", practices: [practice] },
			],
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/It also checks 2 other practices\.$/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Turn on" })).toBeNull();
		await userEvent.click(canvas.getByRole("switch", { name: shipped.name }));
		await expect(args.onTurn).toHaveBeenCalledWith(shipped, false);
	},
});

/** Reviews are off one level up. The switch keeps its value and says so. */
export const OffForTheOrganization = meta.story({
	args: { offFor: "organization" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Reviews are off for the organization/u)).toBeVisible();
		await expect(
			canvas.getByRole("switch", { name: "Check work against this practice" }),
		).toHaveAccessibleDescription(/Off for the organization/u);
	},
});

export const Saving = meta.story({
	args: { pending: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "Check work against this practice" }));
		await expect(args.onTurn).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Reviews" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new Error("Workflows unavailable"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the reviews")).toBeVisible();
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

export const NarrowDark = meta.story({
	args: {
		state: { status: "ready", workflows: [{ ...own, editedByHand: true }, shipped] },
	},
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async () => expectNoPageOverflow(),
});
