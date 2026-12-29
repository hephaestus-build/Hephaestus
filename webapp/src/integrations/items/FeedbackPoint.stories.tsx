import { Link } from "@tanstack/react-router";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { exampleReference } from "@/stories/integrations/test-data";

import { FeedbackPoint } from "@/integrations/items/FeedbackPoint";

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
				{
					reference: exampleReference({
						provider: "GITHUB",
						kind: "scm.pull_request",
						id: "219",
						nativeLabel: "#219",
						title: "Page the dashboard query",
						url: "https://github.com/orbit/app/pull/219",
					}),
					quote: null,
					feedback: (
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/feedback/$itemId"
									params={{ workspaceSlug: "orbit", itemId: "219" }}
								/>
							}
						>
							Your feedback on this work
						</InlineLink>
					),
				},
			],
		},
	},
});

export const WithPlace = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Your feedback on this work" })).toHaveAttribute(
			"href",
			"/w/orbit/feedback/219",
		);
		await expect(
			canvas.getByRole("link", { name: /Page the dashboard query #219/u }),
		).toHaveAttribute("href", "https://github.com/orbit/app/pull/219");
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
