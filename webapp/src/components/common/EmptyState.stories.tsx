import { CodeReviewIcon } from "@primer/octicons-react";
import { FileQuestion, GitPullRequest } from "lucide-react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { EmptyState } from "./EmptyState";

const meta = preview.meta({
	component: EmptyState,
	parameters: {
		layout: "centered",
	},
	tags: ["autodocs"],
	args: {
		icon: <FileQuestion className="size-6" />,
		title: "No content found",
		headingLevel: 2,
		description: "There is no content to display at the moment.",
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No content found" })).toBeVisible();
	},
});

export const WithAction = meta.story({
	args: {
		icon: <GitPullRequest className="size-6" />,
		title: "No pull requests",
		description: "There are no pull requests to display.",
		action: <Button>Create pull request</Button>,
	},
	play: async ({ canvas }) => {
		const action = canvas.getByRole("button", { name: "Create pull request" });
		await expect(action.closest('[data-slot="empty-content"]')).not.toBeNull();
	},
});

export const WithoutDescription = meta.story({
	args: {
		icon: <CodeReviewIcon className="size-6" size={24} />,
		title: "No review activity",
		description: undefined,
	},
});

export const LongDescription = meta.story({
	args: {
		className: "w-64",
		description:
			"There is no review activity that counts in this timeframe. Try a wider timeframe to see earlier reviews, or come back after reviewing an open pull request in one of your workspace’s connected repositories.",
		action: <Button>View repositories</Button>,
	},
	play: async ({ canvas }) => {
		const action = canvas.getByRole("button", { name: "View repositories" });
		const panel = action.closest('[data-slot="empty"]');
		if (!panel) {
			throw new Error("Empty state panel is missing");
		}
		await expect(action.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			panel.getBoundingClientRect().bottom,
		);
	},
});
