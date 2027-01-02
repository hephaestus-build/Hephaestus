import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { LandingFaqSection } from "./LandingFaqSection";

const meta = preview.meta({
	component: LandingFaqSection,
	parameters: { layout: "padded" },
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Where does feedback appear?" }));
		await expect(
			canvas.getByText(
				/A comment on the work appears only while a workspace admin keeps Post on the work on\./u,
			),
		).toBeVisible();
	},
});

export const Conversation = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "What can I ask Hephaestus?" }));
		await expect(
			canvas.getByText(
				/monitored Slack channels.*selected Outline collections.*turn off use of your Slack channel messages/u,
			),
		).toBeVisible();
	},
});
