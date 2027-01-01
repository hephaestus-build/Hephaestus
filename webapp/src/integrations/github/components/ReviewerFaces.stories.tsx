import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as f from "@/integrations/github/foundations/fixtures";
import { ReviewerFaces } from "./ReviewerFaces";

/** Show in one line of a list who reviews a pull request and where each review stands. */
const meta = preview.meta({
	component: ReviewerFaces,
	parameters: { layout: "padded" },
	args: { people: f.reviewers },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "dune-lark: Changes requested" })).toBeVisible();
		await expect(canvas.getByRole("img", { name: "jetty-fern: Approved" })).toBeVisible();
	},
});

/** After four faces, a count names the other reviewers for a screen reader. */
export const MoreThanFour = meta.story({
	args: {
		people: [
			...f.reviewers,
			{ actor: f.author, state: "COMMENTED" },
			{ actor: f.bot, state: "APPROVED" },
			{ actor: f.app, state: "REQUESTED" },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("img")).toHaveLength(4);
		canvas.getByText("tidekeeper: Approved, Harbor Preview: Review requested");
	},
});

/** Without reviewers the line stays empty. */
export const NoReviewers = meta.story({
	args: { people: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("group", { name: "Reviewers" })).toBeNull();
	},
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });
