import type { Meta, StoryObj } from "@storybook/react-vite";
import { expect } from "storybook/test";

import { PERSONAL_READINESS_COPY } from "@/lib/conversation-availability";

import { PersonalConversationNotice } from "./PersonalConversationNotice";

/**
 * Why Hephaestus does not answer in the person's own place yet. The words come from
 * `PERSONAL_READINESS_COPY`, so a refusal at send and the notice before the first question say the
 * same thing and offer the same step, if there is one: the AI choice in Settings.
 */
const meta = {
	component: PersonalConversationNotice,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { readiness: "CHOOSE_AI" },
} satisfies Meta<typeof PersonalConversationNotice>;

export default meta;
type Story = StoryObj<typeof meta>;

/** No AI choice yet: the step is to make one. */
export const ChooseAi: Story = {
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.CHOOSE_AI.title)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Make your AI choice" })).toHaveAttribute(
			"href",
			"/settings#ai-choice",
		);
	},
};

/** A choice made for workspace work does not cover the person's own questions: nothing in Settings changes that yet, so no step shows. */
export const ConfirmScope: Story = {
	args: { readiness: "CONFIRM_SCOPE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.CONFIRM_SCOPE.title)).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
};

/** The person chose No AI: the step is to change the choice. */
export const AiOff: Story = {
	args: { readiness: "AI_OFF" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.AI_OFF.title)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toBeVisible();
	},
};

/** No model for questions outside a workspace: only the instance operator can change it, so no step shows. */
export const NotSetUp: Story = {
	args: { readiness: "NOT_SET_UP" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(PERSONAL_READINESS_COPY.NOT_SET_UP.title)).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
};
