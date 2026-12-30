import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewRequest, gitLabMergeRequest, bob } from "@/stories/activity-story-data";
import { WorkRowContent } from "./WorkRowContent";

const meta = preview.meta({
	component: WorkRowContent,
	args: { reference: reviewRequest.reference, author: bob, captions: [] },
});

export const Default = meta.story({});
export const OwnWork = meta.story({
	args: { reference: gitLabMergeRequest.reference, author: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request · Open")).toBeVisible();
		await expect(canvas.getByText(/aet\/pipelines · GitLab/u)).toBeVisible();
	},
});
export const Unavailable = meta.story({
	args: { reference: { availability: "UNAVAILABLE" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
	},
});
export const InPlace = meta.story({
	args: { reference: gitLabMergeRequest.reference, inPlace: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request · Open")).toBeVisible();
		await expect(canvas.queryByText(/aet\/pipelines · GitLab/u)).toBeNull();
	},
});
