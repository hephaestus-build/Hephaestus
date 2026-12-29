import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabPendingReview } from "@/integrations/gitlab/items/pull-request/Review";

// Read the verdict and comments before submission.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => <GuideSample id="GL-167" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("pending comments")).toBeVisible();
		await expect(canvas.getByText("+21")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-167" register="compact" />,
});

export const Approve = meta.story({
	render: () => (
		<GitLabPendingReview
			register="native"
			verdict="Approve"
			summary="The new test covers both cases."
			notes={[]}
		/>
	),
});
export const Comment = meta.story({
	render: () => (
		<GitLabPendingReview
			register="native"
			verdict="Comment"
			notes={[{ text: "I checked the review app." }]}
		/>
	),
});
