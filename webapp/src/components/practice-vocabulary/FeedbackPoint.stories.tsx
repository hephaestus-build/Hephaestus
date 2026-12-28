import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackPoint } from "./FeedbackPoint";

const meta = preview.meta({
	component: FeedbackPoint,
	args: {
		point: {
			kind: "IMPROVE",
			seen: "Reviewers cannot see how to check your change",
			why: "The dashboard change gives reviewers no steps to check the second page.",
			next: "Describe how to open the second page and what its result should contain.",
			example: null,
			practiceNames: ["State how to verify the change"],
			places: [
				{ label: "#219 Page the dashboard query", quote: null, href: "/w/orbit/feedback/219" },
			],
		},
	},
});

export const WithPlace = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: "#219 Page the dashboard query" }),
		).toHaveAttribute("href", "/w/orbit/feedback/219");
		await expect(canvas.getByText(/^Describe how to open/u)).toBeVisible();
	},
});

export const Keep = meta.story({
	args: {
		point: {
			kind: "KEEP",
			seen: "You explain how to verify the change",
			why: "A reviewer can follow the steps without asking for more details.",
			next: null,
			example: null,
			practiceNames: ["State how to verify the change"],
			places: [],
		},
	},
});
