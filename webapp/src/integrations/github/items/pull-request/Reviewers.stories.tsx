import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubIdentity } from "@/integrations/github/components/Identity";
import { State } from "@/integrations/github/components/State";
import { reviewers, reviews } from "@/integrations/github/components/states";
import * as f from "@/integrations/github/foundations/fixtures";
import { GitHubReviewers } from "@/integrations/github/items/pull-request/MergeBox";
import s from "@/integrations/github/foundations/Primer.module.css";

const reviewersExample = (r: Register) => (
	<GitHubReviewers people={f.reviewers.slice(0, 2)} register={r} />
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Distinguish a request for review from a submitted review. */
export const Default = meta.story({ render: () => reviewersExample("native") });
export const Team = meta.story({
	render: () => (
		<GitHubReviewers
			people={[{ actor: { kind: "team", login: "Schedules" }, state: "REQUESTED" }]}
		/>
	),
});
export const ReRequest = meta.story({
	render: () => (
		<GitHubReviewers
			people={[
				{
					actor: f.reviewer,
					state: "CHANGES_REQUESTED",
					requestReviewUrl: "https://git.harbor.example/harbor-notes/timetable/pull/324",
				},
			]}
		/>
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /to request another review from/u }),
		).toHaveAttribute("href", "https://git.harbor.example/harbor-notes/timetable/pull/324");
	},
});
export const NoReviews = meta.story({ render: () => <GitHubReviewers people={[]} /> });
export const Review = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			<GitHubIdentity actor={f.reviewer} />
			<State state={reviewers.CHANGES_REQUESTED} />
		</div>
	),
});
export const States = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={reviews.REQUESTED} />
			<State state={reviews.PENDING} />
			<State state={reviews.COMMENTED} />
			<State state={reviews.CHANGES_REQUESTED} />
			<State state={reviews.APPROVED} />
			<State state={reviews.DISMISSED} />
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => reviewersExample("compact"),
});
