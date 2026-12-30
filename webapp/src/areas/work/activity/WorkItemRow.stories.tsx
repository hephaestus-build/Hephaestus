import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemGroup } from "@/components/ui/item";
import { ItemScope } from "@/integrations/items/ItemReference";
import { exampleReference } from "@/stories/integrations/test-data";
import { settledPopup } from "@/stories/overlay";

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
	args: { work: reviewRequest, viewerId: ada.id },
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		// Someone else's work names its author; a failing check and each review are named, not only coloured.
		const author = canvas.getByRole("link", { name: /^Bob Brenner/u });
		await expect(author).toBeVisible();
		// The author's preview can render its heading beside the trigger in the top layer.
		await expect(author.closest("p")).toBeNull();
		await userEvent.hover(author);
		const previewPanel = await settledPopup();
		await expect(previewPanel).toHaveTextContent("Bob Brenner");
		await expect(previewPanel.closest("p")).toBeNull();
		await userEvent.unhover(author);
		await userEvent.keyboard("{Escape}");
		await expect(await canvas.findByText("Some checks were not successful")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Pull request.*Open/u })).toBeVisible();
		await expect(
			canvas.getByRole("img", { name: /Ada Lovelace.*review requested/u }),
		).toBeVisible();
		await expect(canvas.getByRole("img", { name: /Chen Wei.*commented/u })).toBeVisible();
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
			canvas.getByRole("img", {
				name: /and Gus Lindqvist.*approved, Eli Novak.*review requested/u,
			}),
		).toBeVisible();
	},
});

export const ChangesRequested = meta.story({
	args: { work: changesRequestedPullRequest },
	play: async ({ canvas }) => {
		// Ada's own pull request names no author.
		await expect(canvas.queryByText("Ada Lovelace")).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("img", { name: /Bob Brenner.*requested changes/u }),
		).toBeVisible();
	},
});

export const Draft = meta.story({
	args: { work: draftPullRequest },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Pull request.*Draft/u })).toBeVisible();
	},
});

export const Issue = meta.story({
	args: { work: assignedIssue },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Issue.*Open/u })).toBeVisible();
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

/** GitLab's merge request, in its own icons and colours; it is Bob's own, so it names nobody. */
export const GitLab = meta.story({
	args: { work: gitLabMergeRequest, viewerId: bob.id },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /!42.*Merge request.*aet\/pipelines.*GitLab.*Open/u }),
		).toBeVisible();
		await expect(await canvas.findByText("Pipeline failed")).toBeVisible();
		await expect(canvas.queryByText("Approved")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Bob Brenner")).not.toBeInTheDocument();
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

export const SameLogin = meta.story({
	args: {
		work: {
			...reviewRequest,
			author: { ...bob, login: ada.login, reference: { ...bob.reference, nativeLabel: ada.login } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Bob Brenner")).toBeVisible();
	},
});

export const Dark = meta.story({ args: { work: approvedPullRequest }, globals: { theme: "dark" } });
