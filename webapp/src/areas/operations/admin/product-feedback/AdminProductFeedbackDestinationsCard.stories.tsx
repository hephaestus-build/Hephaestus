import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { ProductFeedbackDestinations } from "@/api/types.gen";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

import { AdminProductFeedbackDestinationsCard } from "./AdminProductFeedbackDestinationsCard";

const configured = {
	publicRepository: "hephaestus-build/Hephaestus",
	privateRepository: "hephaestus-build/product-feedback",
	llmModelId: 7,
	dailyDraftLimit: 50,
	paused: false,
	noticeVersion: 2,
	publicCheck: "INSTALLED",
	privateCheck: "INSTALLED",
	draftsToday: 12,
	reportsToMove: 0,
	reportIdsToMove: [],
	needsAction: 0,
	lastFiledAt: minutesBefore(25),
	oldestWaitingSince: minutesBefore(3),
	snapshotAt: minutesBefore(1),
} satisfies ProductFeedbackDestinations;

const unset = {
	dailyDraftLimit: 50,
	paused: false,
	noticeVersion: 1,
	publicCheck: "UNSET",
	privateCheck: "UNSET",
	draftsToday: 0,
	reportsToMove: 0,
	reportIdsToMove: [],
	needsAction: 0,
} satisfies ProductFeedbackDestinations;

const models = [
	{ id: 7, displayName: "Drafting model", connectionDisplayName: "University cluster" },
	{ id: 9, displayName: "Large model", connectionDisplayName: "Cloud provider" },
];

const onSave = fn();

const meta = preview.meta({
	component: AdminProductFeedbackDestinationsCard,
	args: { state: { status: "ready", destinations: configured, models, pending: false, onSave } },
	tags: ["autodocs"],
});

/** Saving sends every field, and asks everyone to choose again only when the box is ticked. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Ready")).toHaveLength(2);
		await expect(canvas.getByText("12 of 50")).toBeVisible();
		await expect(
			canvas.queryByRole("checkbox", { name: "Use this different repository" }),
		).toBeNull();
		await userEvent.click(canvas.getByRole("switch", { name: "Pause" }));
		await userEvent.click(canvas.getByRole("checkbox", { name: "Ask everyone to choose again" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save destinations" }));
		await expect(onSave).toHaveBeenCalledWith({
			publicRepository: "hephaestus-build/Hephaestus",
			privateRepository: "hephaestus-build/product-feedback",
			llmModelId: 7,
			dailyDraftLimit: 50,
			paused: true,
			newNoticeVersion: true,
			acceptAnotherRepository: false,
		});
	},
});

/** A fresh instance: nothing is set, so nothing is checked and no health has been counted. */
export const NotSet = meta.story({
	args: { state: { status: "ready", destinations: unset, models, pending: false, onSave } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Not set")).toBeNull();
		await expect(canvas.getByText("None yet")).toBeVisible();
	},
});

/** Each check says what is wrong with the saved repository, and a changed field waits for the save. */
export const ChecksFailing = meta.story({
	args: {
		state: {
			status: "ready",
			destinations: {
				...configured,
				publicCheck: "NOT_PUBLIC",
				privateCheck: "MISSING",
				oldestWaitingSince: hoursBefore(2),
			},
			models,
			pending: false,
			onSave,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not public")).toBeVisible();
		await expect(canvas.getByText("Not reachable")).toBeVisible();
		const field = canvas.getByRole("textbox", { name: "Private repository" });
		await userEvent.clear(field);
		await userEvent.click(field);
		await userEvent.paste("not a repository");
		await expect(canvas.getByText("Enter the repository as owner/name.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save destinations" })).toBeDisabled();
	},
});

/** The saved name now leads to a different repository. A save keeps the saved one until the admin accepts the other. */
export const PrivateRepositoryNameTaken = meta.story({
	args: {
		state: {
			status: "ready",
			destinations: { ...configured, privateCheck: "ANOTHER_REPOSITORY" },
			models,
			pending: false,
			onSave,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Different repository")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", { name: "Pause" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save destinations" }));
		await expect(onSave).toHaveBeenLastCalledWith(
			expect.objectContaining({ paused: true, acceptAnotherRepository: false }),
		);
		await userEvent.click(canvas.getByRole("checkbox", { name: "Use this different repository" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save destinations" }));
		await expect(onSave).toHaveBeenLastCalledWith(
			expect.objectContaining({ acceptAnotherRepository: true }),
		);
		const field = canvas.getByRole("textbox", { name: "Private repository" });
		await userEvent.type(field, "-renamed");
		await expect(
			canvas.queryByRole("checkbox", { name: "Use this different repository" }),
		).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Save destinations" }));
		await expect(onSave).toHaveBeenLastCalledWith(
			expect.objectContaining({ acceptAnotherRepository: false }),
		);
	},
});

/** A limit above the maximum stays as typed and shows its error, so Save waits; it is never changed to 1000. */
export const LimitAboveMaximum = meta.story({
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await userEvent.clear(field);
		await userEvent.type(field, "2000");
		await userEvent.tab();
		await expect(field).toHaveValue("2,000");
		await expect(field).toHaveAttribute("inputmode", "numeric");
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(canvas.getByText("Enter a whole number from 0 to 1000.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save destinations" })).toBeDisabled();
	},
});

export const Saving = meta.story({
	args: { state: { status: "ready", destinations: configured, models, pending: true, onSave } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
});

export const LoadError = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new TypeError("Failed to fetch"),
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not load the product feedback destinations"),
		).toBeVisible();
	},
});
