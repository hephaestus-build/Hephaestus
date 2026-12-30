import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewRequest, gitLabMergeRequest } from "@/stories/activity-story-data";
import { WorkRowContent } from "./WorkRowContent";

const meta = preview.meta({
	component: WorkRowContent,
	args: { work: reviewRequest, captions: [] },
});

export const Default = meta.story({});
export const WithoutAuthor = meta.story({
	args: { work: { ...gitLabMergeRequest, author: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request · Open")).toBeVisible();
		await expect(canvas.getByText(/aet\/pipelines · GitLab/u)).toBeVisible();
	},
});
export const Unavailable = meta.story({
	args: { work: { ...reviewRequest, reference: { availability: "UNAVAILABLE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
	},
});
export const InPlace = meta.story({
	args: { work: gitLabMergeRequest, inPlace: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request · Open")).toBeVisible();
		await expect(canvas.queryByText(/aet\/pipelines · GitLab/u)).toBeNull();
	},
});
