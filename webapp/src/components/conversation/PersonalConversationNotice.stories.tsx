import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PERSONAL_READINESS_COPY } from "@/lib/conversation-availability";

import { PersonalConversationNotice } from "./PersonalConversationNotice";

/**
 * Why Hephaestus does not answer in the person's own place yet. The words come from
 * `PERSONAL_READINESS_COPY`, so a refusal at send and the notice before the first question say the
 * same thing and offer the same step, if there is one: the AI choice in Settings.
 */
const meta = preview.meta({
	component: PersonalConversationNotice,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { readiness: "CHOOSE_AI" },
});

/** No AI choice yet: the step is to make one. */
export const ChooseAi = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.CHOOSE_AI.title)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Make your AI choice" })).toHaveAttribute(
			"href",
			"/settings#ai-choice",
		);
	},
});

/** A choice made for workspace work does not cover the person's own questions: nothing in Settings changes that yet, so no step shows. */
export const ConfirmScope = meta.story({
	args: { readiness: "CONFIRM_SCOPE" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Your AI choice covers your work in a workspace, not the questions you ask here.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** The person chose No AI: the step is to change the choice. */
export const AiOff = meta.story({
	args: { readiness: "AI_OFF" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.AI_OFF.title)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toBeVisible();
	},
});

/** No model for questions outside a workspace: only the instance operator can change it, so no step shows. */
export const NotSetUp = meta.story({
	args: { readiness: "NOT_SET_UP" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.NOT_SET_UP.title)).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
