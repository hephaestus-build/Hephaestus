import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/patterns/page/PageLayout";
import {
	GITLAB_OPEN_WORK,
	MANY_REVIEW_REQUESTS,
	NOTHING_OPEN,
	ONLY_WAITING,
	OPEN_WORK,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import type { OpenWork } from "@/api/types.gen";
import { isAvailableReference } from "@/lib/item-reference";
import { daysBefore } from "@/stories/story-clock";
import { NeedsYou, OpenWorkSections } from "./OpenWorkSections";

/**
 * Open work grouped by the action it needs, as GitHub's pull request inbox and GitLab's merge
 * request homepage group it. A review request other reviewers already settled is not work to do,
 * so it waits folded away with the rest of what waits on someone else — reversibly, with no setting.
 */
const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: OpenWorkSections,
	subcomponents: { NeedsYou },
	decorators: [
		// The two sections are siblings on the Activity page, which spaces them.
		(Story) => (
			<PageLayout>
				<Story />
			</PageLayout>
		),
		withStandardPage,
	],
	args: {
		state: { status: "ready", openWork: OPEN_WORK },
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		// Only what needs Ada is open: a request, what was returned to her, what is approved.
		const [requested, returned, approved, assigned, ...rest] = canvas.getAllByRole("heading", {
			level: 3,
		});
		await expect(requested).toHaveAccessibleName("Review requested 2 pull requests");
		await expect(returned).toHaveAccessibleName("Returned to you 2 pull requests");
		await expect(approved).toHaveAccessibleName("Approved 1 pull request");
		await expect(assigned).toHaveAccessibleName("2 issues");
		await expect(rest).toEqual([]);
		// A subsection at the one weight every layer 1 subsection uses (`Section size="sm"`).
		await expect(requested).toHaveStyle({ fontWeight: "500" });
		// Each row is its tool's own: the review that is asked for stands in the tool's words.
		const asked = await canvas.findAllByText("Review requested");
		await expect(asked.length).toBeGreaterThan(0);
		// A reviewer's own verdict stands on the face, also where the decision of the whole differs.
		// The tool's row loads with its tool, so the faces come after the first paint.
		const verdicts = await canvas.findAllByRole("img", { name: "Bob Brenner: Changes requested" });
		await expect(verdicts.length).toBeGreaterThan(0);
		// What waits on others is folded, with its count, until asked for.
		const waiting = canvas.getByRole("button", { name: /Waiting on others/u });
		await expect(waiting).toHaveAccessibleName("Waiting on others · 7");
		await expect(waiting).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(waiting);
		await expect(
			canvas.getByRole("heading", { name: /Covered by other reviewers/u }),
		).toBeVisible();
		await expect(canvas.getByRole("heading", { name: /Drafts/u })).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: "Requested from your team 2 pull requests" }),
		).toBeVisible();
		// A request Ada already approved, still listed as GitLab lists it, waits as hers done.
		await expect(
			canvas.getByRole("heading", { name: "Reviewed by you 1 pull request" }),
		).toBeVisible();
	},
});

const onReviewNow = fn();

/**
 * In a workspace that reviews practices, Ada can ask for a review of her own code changes and
 * the issues assigned to her; a request to review someone else's work offers none.
 */
export const ReviewNow = meta.story({
	args: { reviewNow: { onReviewNow, requesting: new Set([104]) } },
	play: async ({ canvas, userEvent }) => {
		// Her three own code changes returned or approved and her other assigned issue; the two
		// review requests shown above them offer none, and the issue being asked about waits.
		await expect(canvas.getAllByRole("button", { name: /^Request review/u })).toHaveLength(4);
		await expect(
			canvas.getByRole("button", { name: /^Requesting review… .*#1374/u }),
		).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(canvas.getByRole("button", { name: /^Request review .*#2301/u }));
		await expect(onReviewNow).toHaveBeenCalledWith(expect.objectContaining({ id: 102 }));
	},
});

/** The server lists the most recently updated team requests and says there are more. */
export const MoreTeamRequestsThanListed = meta.story({
	args: {
		state: {
			status: "ready",
			openWork: {
				...OPEN_WORK,
				teamReviewRequests: { ...OPEN_WORK.teamReviewRequests, hasMore: true },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Showing the 2 most recently updated of your shared review requests."),
		).toBeVisible();
	},
});

/**
 * Nothing needs Ada; what she has open waits on reviewers, and the one request is covered. The
 * server can leave out a repository that it cannot confirm, so the line below says what is listed.
 */
export const NothingNeedsYou = meta.story({
	args: { state: { status: "ready", openWork: ONLY_WAITING } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus checks which work you can access before showing it here."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Waiting on others/u })).toHaveAccessibleName(
			"Waiting on others · 3",
		);
		await expect(canvas.getByText("No assigned issues to show")).toBeVisible();
	},
});

export const NothingOpen = meta.story({
	args: { state: { status: "ready", openWork: NOTHING_OPEN } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: /Waiting on others/u }),
		).not.toBeInTheDocument();
	},
});

/** The server lists the most recently updated requests and says there are more; one line says so. */
export const MoreThanListed = meta.story({
	args: { state: { status: "ready", openWork: MANY_REVIEW_REQUESTS } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Review requested 8 pull requests" }),
		).toBeVisible();
		await expect(
			canvas.getByText("Showing the 8 most recently updated of your review requests."),
		).toBeVisible();
	},
});

export const GitLab = meta.story({
	args: {
		state: { status: "ready", openWork: GITLAB_OPEN_WORK },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Review requested 2 merge requests" }),
		).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Approved 1 merge request" })).toBeVisible();
		const numbered = await canvas.findAllByText(/^aet\/pipelines!\d+$/u);
		await expect(numbered.length).toBeGreaterThan(0);
	},
});

/** The two sources reuse local IDs. Only the server knows whether a list has more results. */
export const MixedSources = meta.story({
	args: {
		state: {
			status: "ready",
			openWork: {
				...NOTHING_OPEN,
				reviewRequests: {
					content: [
						...OPEN_WORK.reviewRequests.content.slice(0, 2),
						...GITLAB_OPEN_WORK.reviewRequests.content.slice(0, 1),
					],
					hasMore: true,
				},
				issues: {
					content: [...OPEN_WORK.issues.content, ...GITLAB_OPEN_WORK.issues.content],
					hasMore: false,
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "Review requested 2 pull requests GitHub" }),
		).toBeVisible();
		await expect(
			canvas.getByRole("heading", {
				name: "Review requested 1 merge request GitLab gitlab.example.com",
			}),
		).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "2 issues GitHub" })).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: "2 issues GitLab gitlab.example.com" }),
		).toBeVisible();
		await expect(
			canvas.getByText("Showing the 3 most recently updated of your review requests."),
		).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
		await expect(canvas.getByRole("heading", { name: "Assigned issues" })).toBeVisible();
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: { state: { status: "error", pending: false, error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

function directRequest(openWork: OpenWork, index: number, days: number, id: string) {
	const work = openWork.reviewRequests.content[index];
	if (!work || !isAvailableReference(work.reference)) {
		throw new Error("Missing review request.");
	}
	return {
		source: work.reference,
		openWork: {
			...NOTHING_OPEN,
			viewerId: openWork.viewerId,
			reviewRequests: {
				hasMore: false,
				content: [
					{
						...work,
						reference: { ...work.reference, itemId: id },
						reviewers: work.reviewers?.map((reviewer) =>
							reviewer.user.id === openWork.viewerId
								? { ...reviewer, requestedAt: daysBefore(days), requestedBy: work.author }
								: reviewer,
						),
					},
				],
			},
		},
	};
}

export const AcrossTools = meta.story({
	render: ({ state }) => (
		<NeedsYou
			state={state}
			groups={{
				status: "ready",
				groups: [
					directRequest(OPEN_WORK, 0, 1, "101"),
					directRequest(GITLAB_OPEN_WORK, 1, 2, "102"),
				],
			}}
			itemLink={(id) => <a href={`#item-${id}`} />}
		/>
	),
	play: async ({ canvas }) => {
		const list = within(canvas.getByRole("list", { name: "Work that needs your attention" }));
		const earlier = list.getByRole("link", { name: /Batch the reviewer lookup/u });
		const later = list.getByRole("link", { name: /Show open work/u });
		await expect(earlier).toHaveAttribute("href", "#item-102");
		await expect(earlier).toAppearBefore(later);
		await expect(canvas.getAllByText(/asked for your review/u)).toHaveLength(2);
		await expectNoPageOverflow();
	},
});
export const NoRequests = meta.story({
	render: () => <NeedsYou state={{ status: "ready", openWork: ONLY_WAITING }} />,
});
export const LoadingRequests = meta.story({
	render: () => <NeedsYou state={{ status: "loading" }} />,
});
export const FailedRequests = meta.story({
	render: () => (
		<NeedsYou
			state={{ status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() }}
		/>
	),
});
