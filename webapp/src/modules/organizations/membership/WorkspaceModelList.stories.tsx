import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { WorkspaceOnboarding } from "@/api/types.gen";

import { WorkspaceModelList } from "./WorkspaceModelList";

const aiOptions = [
	{
		choice: "IN_HOUSE_ONLY",
		practiceReviewsReady: false,
		conversationReady: false,
		models: [],
	},
	{
		choice: "CLOUD",
		practiceReviewsReady: true,
		conversationReady: true,
		models: [
			{
				name: "Qwen3",
				brand: "QWEN",
				connectionPlatform: "LOGOS",
				dataHandlingTier: "IN_HOUSE",
			},
			{
				name: "gpt-6-luna",
				brand: "OPENAI",
				connectionPlatform: "AZURE",
				dataHandlingTier: "CLOUD",
			},
			{ name: "Team model", dataHandlingTier: "IN_HOUSE" },
		],
	},
] satisfies WorkspaceOnboarding["aiOptions"];

/** The models below a member's AI choice: which can handle their work, and who runs each one. */
const meta = preview.meta({
	component: WorkspaceModelList,
	args: { setup: { workspaceName: "Engineering", aiOptions }, choice: "CLOUD" },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const models = canvas.getByRole("region", { name: "Models in Engineering" });
		await expect(models).toHaveTextContent("Qwen3");
		await expect(models).toHaveTextContent("OpenAI · through Microsoft Azure");
		await expect(models).toHaveTextContent("Team model");
		await expect(models.querySelectorAll("img")).toHaveLength(4);
		await expect(within(models).getAllByRole("listitem")).toHaveLength(3);
	},
});

/** Logos is where the requests go. The admin's declaration, not the mark, makes the model cloud. */
export const ProviderOperatedLogos = meta.story({
	args: {
		setup: {
			workspaceName: "Engineering",
			aiOptions: [
				{
					choice: "CLOUD",
					practiceReviewsReady: true,
					conversationReady: true,
					models: [
						{
							name: "Qwen3",
							brand: "QWEN",
							connectionPlatform: "LOGOS",
							dataHandlingTier: "CLOUD",
						},
					],
				},
			],
		},
	},
	play: async ({ canvas }) => {
		const models = canvas.getByRole("region", { name: "Models in Engineering" });
		await expect(models).toHaveTextContent("through Logos");
		await expect(within(models).getByText("Cloud")).toBeVisible();
	},
});

/** No model of the workspace serves the choice, so there is nothing to list. */
export const NoModels = meta.story({
	args: { choice: "IN_HOUSE_ONLY" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("region")).toBeNull();
	},
});
