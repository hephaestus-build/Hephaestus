import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import {
	gitlabMergeRequest,
	outlineDocument,
	reviewItem,
	slackConversation,
	trackerIssue,
} from "@/areas/reviews/practice-trace/fixtures";
import { ReviewItemLabel, ReviewItemLink } from "./ReviewItem";

const meta = preview.meta({
	component: ReviewItemLabel,
	parameters: { layout: "padded", chromatic: { viewports: [1440] } },
	args: { item: reviewItem },
});

export const GitHubPullRequest = meta.story({
	name: "GitHub pull request",
	play: async ({ canvas }) => {
		canvas.getByText("ls1intum/Hephaestus · #1423");
	},
});

export const GitLabMergeRequest = meta.story({
	name: "GitLab merge request",
	args: { item: gitlabMergeRequest },
	play: async ({ canvas }) => {
		canvas.getByText("platform/billing-service · !88");
	},
});

export const GitHubIssue = meta.story({
	name: "GitHub issue",
	args: { item: trackerIssue },
	play: async ({ canvas }) => {
		canvas.getByText("ls1intum/Hephaestus · #204");
	},
});

export const SlackConversation = meta.story({ args: { item: slackConversation } });

export const OutlineDocument = meta.story({ args: { item: outlineDocument } });

const TITLE = "Cache the workspace member lookup on the review path";

export const ExternalLink = meta.story({
	args: { item: { ...reviewItem, title: TITLE } },
	render: (args) => (
		<div className="space-y-1">
			<ReviewItemLink {...args} />
			<p className="text-sm text-muted-foreground">{TITLE}</p>
		</div>
	),
	play: async ({ canvas }) => {
		const link = canvas.getByRole("link");
		await expect(link).toHaveAttribute("target", "_blank");
		await expect(canvas.getByText(TITLE).closest("a")).toBeNull();
	},
});

export const WithoutAProvider = meta.story({
	args: { item: { ...reviewItem, provider: undefined } },
});

export const WithoutAUrl = meta.story({
	render: (args) => <ReviewItemLink {...args} />,
	args: { item: { ...reviewItem, url: undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

export const LongTitle = meta.story({
	args: {
		item: {
			...reviewItem,
			container: "hephaestus-administration-and-practice-feedback-platform",
		},
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Unresolved = meta.story({ args: { item: undefined } });
