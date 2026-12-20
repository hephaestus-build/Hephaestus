import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { expectGenuinelyDisabled } from "@/test/controls";

import { AiChoiceSection } from "./AiChoiceSection";

const IN_HOUSE = /^In-house /u;
const CLOUD = /^Cloud /u;
const NO_AI = /^No AI /u;

const meta = preview.meta({
	component: AiChoiceSection,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { pending: false, retryPending: false, choice: undefined, onSave: fn() },
});

export const Unanswered = meta.story({
	play: async ({ canvas }) => {
		const radios = canvas.getAllByRole("radio");
		await expect(radios).toHaveLength(3);
		for (const name of [IN_HOUSE, CLOUD, NO_AI]) {
			await expect(canvas.getByRole("radio", { name })).not.toBeChecked();
		}
		const group = canvas.getByRole("radiogroup", { name: "Which AI may answer your questions?" });
		await expect(group).toHaveAttribute("data-agent-hidden");
		for (const radio of radios) {
			await expect(radio.querySelector('[data-slot="ai-choice-header"] img')).toBeNull();
		}
		// Each answer says which models it permits and where requests may go, and ranks none of them.
		await expect(canvas.getByRole("radio", { name: IN_HOUSE })).toHaveAccessibleName(
			/Your own questions use Only in-house models Your own questions go to Only your organization/u,
		);
		await expect(canvas.getByRole("radio", { name: CLOUD })).toHaveAccessibleName(
			/Your own questions use In-house and cloud models Your own questions go to Your organization or a cloud provider/u,
		);
		await expect(canvas.getByRole("radio", { name: NO_AI })).toHaveAccessibleName(
			/AI help No new AI requests Your own questions use None Your own questions go to Nowhere/u,
		);
		await expect(canvas.queryByText("Speed")).toBeNull();
		const save = canvas.getByRole("button", { name: "Save AI choice" });
		await expectGenuinelyDisabled(save);
		await expect(save).toHaveAccessibleDescription(
			"Applies in all your workspaces. You can change your answer at any time.",
		);
	},
});

export const Answered = meta.story({
	args: { choice: "CLOUD" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: CLOUD })).toBeChecked();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Save AI choice" }));
		// A change of the AI choice that a page tool made is a bad record (ADR 0170 decision 4).
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toHaveAttribute(
			"data-agent-hidden",
		);
		const noAi = canvas.getByRole("radio", { name: NO_AI });
		await userEvent.click(noAi);
		await expect(noAi).toBeChecked();
		await expect(noAi).not.toHaveTextContent("Current");
		await expect(canvas.getByRole("radio", { name: CLOUD })).not.toBeChecked();
		await expect(canvas.getByRole("radio", { name: CLOUD })).toHaveTextContent("Current");
		await expect(canvas.getByRole("button", { name: "Save AI choice" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Save AI choice" }));
		await expect(args.onSave).toHaveBeenCalledWith("NO_AI");
	},
});

/** Under a saved choice, the one control that extends it to the questions asked outside a workspace. */
export const CoversOwnQuestions = meta.story({
	args: {
		choice: "CLOUD",
		personalUse: { readiness: "CONFIRM_SCOPE", onConfirm: fn(), onWithdraw: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Use it outside a workspace too" }));
		await expect(args.personalUse?.onConfirm).toHaveBeenCalledOnce();
	},
});

export const Saving = meta.story({
	args: { choice: "CLOUD", pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		const noAi = canvas.getByRole("radio", { name: NO_AI });
		await expect(noAi).toHaveAttribute("aria-disabled", "true");
		await expect(noAi).toHaveAttribute("tabindex", "-1");
	},
});

export const Loading = meta.story({
	args: { loading: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("radio")).toHaveLength(0);
		await expect(canvas.getByText("Loading your AI choice…")).toBeVisible();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Save AI choice" }));
	},
});

export const LoadFailed = meta.story({
	args: {
		isError: true,
		// A failed read of the choice hides the control too: there is no choice to extend.
		personalUse: { readiness: "CONFIRM_SCOPE", onConfirm: fn(), onWithdraw: fn() },
		error: new globalThis.Error("Connection unavailable"),
		onRetry: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryAllByRole("radio")).toHaveLength(0);
		await expect(
			canvas.queryByRole("button", { name: "Use it outside a workspace too" }),
		).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.onRetry).toHaveBeenCalledOnce();
	},
});

export const Narrow = meta.story({
	args: { choice: "IN_HOUSE_ONLY" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		// The viewport parameter is applied by the viewport addon and ignored where it is not; at
		// 1440px the overflow assertion below would pass without proving anything.
		await expect(window.innerWidth).toBe(320);
		await expectNoPageOverflow();
		// One column: every card starts below the one before it.
		const cards = canvas.getAllByRole("radio").map((radio) => radio.getBoundingClientRect());
		for (let index = 1; index < cards.length; index += 1) {
			const above = cards[index - 1];
			const card = cards[index];
			if (!above || !card) {
				throw new Error("Expected three cards");
			}
			await expect(card.top).toBeGreaterThanOrEqual(above.bottom);
			await expect(card.left).toBe(above.left);
		}
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	args: { choice: "CLOUD" },
});
