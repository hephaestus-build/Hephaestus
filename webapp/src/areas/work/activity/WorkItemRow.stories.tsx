import type { StoryContext } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemGroup } from "@/components/ui/item";

import { getProviderSlug } from "@/lib/provider/provider-terms";
import {
	ada,
	approvedPullRequest,
	assignedIssue,
	bob,
	changesRequestedPullRequest,
	draftPullRequest,
	gitLabMergeRequest,
	longTitlePullRequest,
	reviewRequest,
	twoTeamsReviewRequest,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkItemRow, type WorkItemRowProps } from "./WorkItemRow";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: WorkItemRow,
	decorators: [
		// A row is a list item, so it renders inside the list it belongs to, in its provider's colours.
		(Story, { args }: StoryContext<WorkItemRowProps>) => (
			<ItemGroup
				variant="outline"
				render={<ul />}
				data-provider={getProviderSlug(args.providerType)}
			>
				<Story />
			</ItemGroup>
		),
		withStandardPage,
	],
	args: { work: reviewRequest, providerType: "GITHUB", login: ada.login },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// Someone else's work names its author; a failing check and each review are named, not only coloured.
		await expect(canvas.getByText("by Bob Brenner")).toBeVisible();
		await expect(canvas.getByText("Checks failing")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Open pull request" })).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Ada Lovelace review requested" })).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Chen Wei commented" })).toBeVisible();
	},
});

/** Six reviewers: four faces with where each review stands, then how many more. */
export const ManyReviewers = meta.story({
	args: { work: approvedPullRequest },
	play: async ({ canvas }) => {
		const reviewers = canvas.getByRole("list", { name: "Reviewers" });
		await expect(reviewers.querySelectorAll("li")).toHaveLength(5);
		await expect(reviewers).toHaveTextContent("+2");
		await expect(
			canvas.getByRole("img", { name: "and Gus Lindqvist approved, Eli Novak review requested" }),
		).toBeVisible();
	},
});

export const ChangesRequested = meta.story({
	args: { work: changesRequestedPullRequest },
	play: async ({ canvas }) => {
		// Ada's own pull request names no author.
		await expect(canvas.queryByText("Ada Lovelace")).not.toBeInTheDocument();
		await expect(canvas.getByRole("img", { name: "Bob Brenner requested changes" })).toBeVisible();
	},
});

export const Draft = meta.story({
	args: { work: draftPullRequest },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Draft pull request" })).toBeVisible();
	},
});

export const Issue = meta.story({
	args: { work: assignedIssue },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Open issue" })).toBeVisible();
	},
});

export const LongTitle = meta.story({
	args: { work: longTitlePullRequest },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** A request to two of Ada's teams names both, and the caption wraps rather than overflows. */
export const TeamRequest = meta.story({
	args: { work: twoTeamsReviewRequest },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("through payments and Billing Reliability")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** GitLab's merge request, in its own icons and colours; it is Bob's own, so it names nobody. */
export const GitLab = meta.story({
	args: { work: gitLabMergeRequest, providerType: "GITLAB", login: bob.login },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "Open merge request" })).toBeVisible();
		await expect(canvas.getByText("pipelines !42")).toBeVisible();
	},
});

const onReviewNow = fn();

/** Ada's own pull request, in a workspace that reviews practices: she can ask for a review now. */
export const ReviewNow = meta.story({
	args: { work: changesRequestedPullRequest, reviewNow: { onReviewNow, asking: false } },
	play: async ({ canvas, userEvent }) => {
		// The visible words come first in the name, and the name says which work it asks about.
		const button = canvas.getByRole("button", { name: "Request review: Hephaestus #2301" });
		await userEvent.click(button);
		await expect(onReviewNow).toHaveBeenCalledOnce();
	},
});

/** While the ask is on its way the button says so and takes no second press. */
export const Asking = meta.story({
	args: { work: assignedIssue, reviewNow: { onReviewNow: fn(), asking: true } },
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "Requesting review…: Hephaestus #1374" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		await expect(button).toHaveTextContent("Requesting review…");
	},
});

/** The action wraps under the title rather than widening the page. */
export const ReviewNowReflow = meta.story({
	args: { work: longTitlePullRequest, reviewNow: { onReviewNow: fn(), asking: false } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ args: { work: approvedPullRequest }, globals: { theme: "dark" } });
