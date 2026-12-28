import { useState } from "react";
import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";

import { PracticeFeedbackDisclosure } from "./PracticeFeedbackDisclosure";

const card = NEW_FEEDBACK_CARD;

const disclosure = {
	id: card.feedbackId,
	headline: card.headline,
	practice: card.practiceName,
	workspace: "Orbit Labs",
	preparedAt: card.preparedAt,
	progress: <span>1 of 3 clean pieces of work</span>,
	state: "new",
	open: true,
	onOpenChange: fn(),
} as const;

const meta = preview.meta({
	component: PracticeFeedbackDisclosure,
	args: { disclosure: { ...disclosure, detail: { status: "ready", card } } },
});

function OpenableCard() {
	const [open, setOpen] = useState(false);
	return (
		<PracticeFeedbackDisclosure
			disclosure={{
				...disclosure,
				open,
				onOpenChange: setOpen,
				detail: { status: "ready", card },
			}}
			why={<button type="button">Why?</button>}
			discuss={<button type="button">Discuss</button>}
			onResolve={fn()}
			onDisagree={fn()}
		/>
	);
}

export const Closed = meta.story({
	render: () => <OpenableCard />,
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", { name: /Orbit Labs/u });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(canvas.queryByRole("article")).toBeNull();
		await userEvent.click(trigger);
		await expect(canvas.getByText("Work reviewed for this practice")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "I fixed this" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Does not fit my work" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Disagree" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Why?" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Discuss" })).toBeVisible();
	},
});

export const Opening = meta.story({
	render: () => (
		<PracticeFeedbackDisclosure disclosure={{ ...disclosure, detail: { status: "loading" } }} />
	),
});

export const CopyOnlyPreview = meta.story({
	args: {
		disclosure: {
			...disclosure,
			headline: "This page no longer shows this feedback",
			practice: "#223",
			progress: undefined,
			open: false,
			state: undefined,
			detail: { status: "loading" },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: /no longer shows this feedback/u }),
		).toBeVisible();
		await expect(canvas.queryByText("Closed", { exact: true })).toBeNull();
	},
});

export const WorkFinished = meta.story({
	args: {
		disclosure: {
			...disclosure,
			statusDetail: "Work finished",
			progress: undefined,
			open: false,
			state: "closed",
			detail: { status: "loading" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Work finished/u })).toBeVisible();
	},
});

export const Unavailable = meta.story({
	render: () => (
		<PracticeFeedbackDisclosure
			disclosure={{
				...disclosure,
				detail: {
					status: "error",
					error: new Error("Read unavailable"),
					pending: false,
					onRetry: fn(),
				},
			}}
		/>
	),
});
