import type { StoryContext } from "@storybook/react-vite";
import { expect, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { FeedbackCheck } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";

import { deniedFeedbackCheck } from "@/mocks/fixtures/review-items";
import { FeedbackChecks } from "./FeedbackChecks";

const allowedCheck: FeedbackCheck = {
	...deniedFeedbackCheck,
	allowed: true,
	reason: null,
	facts: { ...deniedFeedbackCheck.facts, currentVersion: true },
};

const outOfScopeCheck: FeedbackCheck = {
	...deniedFeedbackCheck,
	stage: "AUTOMATIC",
	reason: "OUTSIDE_CURRENT_SCOPE",
	facts: { ...deniedFeedbackCheck.facts, inScope: false, currentVersion: true },
};

async function openCheck(canvas: StoryContext["canvas"], name: RegExp) {
	await userEvent.click(canvas.getByRole("button", { name }));
}

const meta = preview.meta({
	component: FeedbackChecks,
	args: { checks: [deniedFeedbackCheck] },
});

export const Stopped = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Why this was not sent" })).toBeVisible();
		await openCheck(canvas, /Final send/u);
		await expect(canvas.getByText("Stopped")).toBeVisible();
		await expect(
			await canvas.findByText(
				"Hephaestus could not confirm that the check still applied, so it did not send this feedback.",
			),
		).toBeVisible();
		await expect(canvas.getByText("Reviewed version is current").nextSibling).toHaveTextContent(
			"no",
		);
	},
});

export const VersionUnavailable = meta.story({
	args: { checks: [{ ...deniedFeedbackCheck, reason: "UNCORROBORATED" }] },
	play: async ({ canvas }) => {
		await openCheck(canvas, /Final send/u);
		await expect(
			await canvas.findByText("Hephaestus could not check whether this version is still current."),
		).toBeVisible();
	},
});

export const Allowed = meta.story({
	args: { checks: [allowedCheck] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Feedback checks" })).toBeVisible();
		await openCheck(canvas, /Final send/u);
		await expect(canvas.getByText("Allowed")).toBeVisible();
		await expect(await canvas.findByText("In review scope")).toBeVisible();
	},
});

/** Under a section already called "Checks", the box names itself only when a check stopped. */
export const InChecksSection = meta.story({
	args: { checks: [allowedCheck], inChecksSection: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("heading", { name: "Feedback checks" }),
		).not.toBeInTheDocument();
		await expect(canvas.getByRole("heading", { level: 4, name: /Final send/u })).toBeVisible();
		await openCheck(canvas, /Final send/u);
		await expect(canvas.getByText("Allowed")).toBeVisible();
	},
});

export const StoppedInChecksSection = meta.story({
	args: { checks: [deniedFeedbackCheck], inChecksSection: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Why this was not sent" })).toBeVisible();
		await expect(canvas.getByRole("heading", { level: 5, name: /Final send/u })).toBeVisible();
	},
});

export const PassedThenStopped = meta.story({
	args: { checks: [{ ...allowedCheck, stage: "COMPOSITION" }, outOfScopeCheck] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Why this was not sent" })).toBeVisible();
		const composition = canvas.getByRole("button", { name: /^Composition .*Allowed$/u });
		const automatic = canvas.getByRole("button", { name: /^Automatic approval .*Stopped$/u });
		await userEvent.tab();
		await expect(composition).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await canvas.findByRole("region", { name: /^Composition .*Allowed$/u });
		await expect(composition).toHaveFocus();

		await userEvent.tab();
		await expect(automatic).toHaveFocus();
		await userEvent.keyboard(" ");
		const stopped = await canvas.findByRole("region", { name: /^Automatic approval .*Stopped$/u });
		await expect(within(stopped).getByText("In review scope")).toBeVisible();
		await expect(composition).toHaveAttribute("aria-expanded", "true");
		await expect(automatic).toHaveFocus();

		await userEvent.tab({ shift: true });
		await expect(composition).toHaveFocus();
		await userEvent.keyboard(" ");
		await waitFor(async () => expect(composition).toHaveAttribute("aria-expanded", "false"));
		await expect(composition).toHaveFocus();
		await expect(automatic).toHaveAttribute("aria-expanded", "true");
	},
});

export const NoChecks = meta.story({
	args: { checks: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).not.toBeInTheDocument();
	},
});

export const Reflow = meta.story({
	args: {
		checks: [outOfScopeCheck],
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await openCheck(canvas, /Automatic approval/u);
		await expect(await canvas.findByText("In review scope")).toBeVisible();
		await expectNoPageOverflow();
	},
});
