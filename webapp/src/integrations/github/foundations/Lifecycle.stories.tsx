import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GitHubDiff } from "@/integrations/github/components/Diff";
import { GitHubReviewers, GitHubMergeBox } from "@/integrations/github/items/pull-request/MergeBox";
import { checkBoard } from "@/stories/integrations/contrast";
import { DayOfWork, PullConversation } from "./board";
import { author, maintainer, merged, diff, resolved, reviewers } from "./fixtures";
import { Lifecycle, WorkAndState } from "./Lifecycle";

import { GitHubPullHeader } from "@/integrations/github/items/pull-request/Work";

import s from "./Primer.module.css";

/** Follow the people and events that change an issue, pull request or check. */
const meta = preview.meta({ component: Lifecycle, parameters: { layout: "fullscreen" } });
export const Board = meta.story({
	play: checkBoard,
});

export const WorkStates = meta.story({ render: () => <WorkAndState /> });
export const PullRequest = meta.story({ render: () => <PullConversation register="native" /> });
export const FromDraftToDeployment = meta.story({ render: () => <DayOfWork register="native" /> });
export const CompactTimeline = meta.story({ render: () => <DayOfWork register="compact" /> });

export const MergedByMaintainer = meta.story({
	render: () => <GitHubPullHeader work={merged} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText(maintainer.login)).toBeVisible();
		await expect(canvas.queryByText(author.login)).toBeNull();
	},
});
export const ApprovalStillRequired = meta.story({
	render: () => (
		<div className={cn(s.base, s.stack)}>
			<GitHubReviewers people={reviewers.slice(1)} />
			<GitHubMergeBox data={{ decision: "REVIEW_REQUIRED", checks: { state: "SUCCESS" } }} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("Approved")).toBeVisible();
		await expect(canvas.getByText("Review required")).toBeVisible();
		await expect(canvas.getByText("All checks have passed")).toBeVisible();
	},
});

export const ResolvedOnAnOlderRevision = meta.story({
	render: () => <GitHubDiff diff={{ ...diff, thread: resolved }} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Resolved")).toBeVisible();
		await expect(canvas.getByText("Outdated")).toBeVisible();
		await expect(canvas.getByText("Applied")).toBeVisible();
	},
});
