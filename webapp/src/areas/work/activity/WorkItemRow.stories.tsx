import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemGroup } from "@/components/ui/item";
import { ItemScope } from "@/integrations/items/ItemReference";
import { exampleReference } from "@/stories/integrations/test-data";

import {
	approvedPullRequest,
	assignedIssue,
	changesRequestedPullRequest,
	draftPullRequest,
	gitLabMergeRequest,
	longTitlePullRequest,
	reviewRequest,
	twoTeamsReviewRequest,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkItemRow } from "./WorkItemRow";

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: WorkItemRow,
	decorators: [
		// A row is a list item, so it renders inside a list.
		(Story) => (
			<ItemGroup variant="outline" render={<ul />}>
				<Story />
			</ItemGroup>
		),
		withStandardPage,
	],
	args: { work: reviewRequest },
});

/** The tool's own row: the state, the checks, the review that is asked for, the author and the reviewers. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("img", { name: "pull request · Open" })).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /^Show open work on the Activity page/u }),
		).toHaveAttribute("href", expect.stringContaining("/pull/2310"));
		await expect(canvas.getByText("Checks failing")).toBeVisible();
		await expect(canvas.getByText("Review requested")).toBeVisible();
		await expect(canvas.getByText("bob")).toBeVisible();
	},
});

/** Six reviewers: four faces, each with where its review stands, then how many more. */
export const ManyReviewers = meta.story({
	args: { work: approvedPullRequest },
	play: async ({ canvas }) => {
		const reviewers = await canvas.findByRole("group", { name: "Reviewers" });
		await expect(
			within(reviewers).getAllByRole("img", {
				name: /: (?:Approved|Review requested|Commented|Changes requested)$/u,
			}),
		).toHaveLength(4);
		// The two that have no face are named with their verdicts for a screen reader.
		await expect(reviewers).toHaveTextContent(
			/\+2\s*Gus Lindqvist: Approved, Eli Novak: Review requested/u,
		);
	},
});

export const ChangesRequested = meta.story({
	args: { work: changesRequestedPullRequest },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Changes requested")).toBeVisible();
	},
});

export const Draft = meta.story({
	args: { work: draftPullRequest },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("img", { name: "pull request · Draft" })).toBeVisible();
	},
});

export const Issue = meta.story({
	args: { work: assignedIssue },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("img", { name: "issue · Open" })).toBeVisible();
	},
});

/** The reason the work waits comes from the list, under the tool's own facts. */
export const WithReason = meta.story({
	args: { reason: <span>Ada Lovelace asked you on Friday</span> },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Ada Lovelace asked you on Friday")).toBeVisible();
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
		await expect(canvas.getByText("payments")).toBeVisible();
		await expect(canvas.getByText("Billing Reliability")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const GitLab = meta.story({
	args: { work: gitLabMergeRequest },
	play: async ({ canvas }) => {
		// The project with the number stands only in GitLab's own row, which loads after the plain one.
		await expect(await canvas.findByText("aet/pipelines!42")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "Merge request · Open" })).toBeVisible();
		await expect(canvas.getByText("Pipeline failed")).toBeVisible();
		// Each reviewer's face says where the review stands.
		const reviewers = within(canvas.getByRole("group", { name: "Reviewers" }));
		await expect(reviewers.getByRole("img", { name: /^Ada Lovelace: /u })).toBeVisible();
		await expect(reviewers.getByRole("img", { name: /^Chen Wei: /u })).toBeVisible();
		await expect(canvas.queryByText("Approved")).not.toBeInTheDocument();
		await expect(canvas.getByText("Bob Brenner")).toBeVisible();
	},
});

export const GitLabDecision = meta.story({
	args: { work: { ...gitLabMergeRequest, checks: undefined, reviewDecision: "APPROVED" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Approved")).toBeVisible();
		await expect(canvas.queryByText(/Pipeline failed|No pipeline/u)).not.toBeInTheDocument();
	},
});

const onReviewNow = fn();

/** Ada's own pull request, in a workspace that reviews practices: she can ask for a review now. */
export const ReviewNow = meta.story({
	args: { work: changesRequestedPullRequest, reviewNow: { onReviewNow, asking: false } },
	play: async ({ canvas, userEvent }) => {
		// The visible words come first in the name, and the name says which work it asks about.
		const button = canvas.getByRole("button", { name: /^Request review .*#2301/u });
		await userEvent.click(button);
		await expect(onReviewNow).toHaveBeenCalledOnce();
	},
});

/** While the ask is on its way the button says so and takes no second press. */
export const Asking = meta.story({
	args: { work: assignedIssue, reviewNow: { onReviewNow: fn(), asking: true } },
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: /^Requesting review… .*#1374/u });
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

export const Unavailable = meta.story({
	args: {
		work: { ...reviewRequest, reference: { availability: "UNAVAILABLE" } },
		reviewNow: { onReviewNow: fn(), asking: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Bob Brenner")).not.toBeInTheDocument();
	},
});

const ambiguousChange = exampleReference({
	provider: "GITLAB",
	kind: "scm.pull_request",
	id: "100",
	title: "Build",
	nativeLabel: "!42",
	url: "https://gitlab.example.com/group/project/-/merge_requests/42",
});
export const Ambiguous = meta.story({
	args: {
		work: { ...changesRequestedPullRequest, reference: ambiguousChange },
		reviewNow: { onReviewNow: fn(), asking: false },
	},
	decorators: [
		(Story) => (
			<ItemScope
				items={[
					ambiguousChange,
					{
						...ambiguousChange,
						id: "101",
						origin: { ...ambiguousChange.origin, sourceKey: "second" },
					},
				]}
			>
				<Story />
			</ItemScope>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 of 2")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /Build/u })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: /Request review/u })).not.toBeInTheDocument();
	},
});

export const Removed = meta.story({
	args: {
		work: {
			...changesRequestedPullRequest,
			reference: { ...ambiguousChange, availability: "REMOVED" },
		},
		reviewNow: { onReviewNow: fn(), asking: false },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Removed")).toBeVisible();
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const Dark = meta.story({ args: { work: approvedPullRequest }, globals: { theme: "dark" } });
