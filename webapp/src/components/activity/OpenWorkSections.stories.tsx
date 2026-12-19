import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { PageLayout } from "@/components/layout/PageLayout";
import {
	ada,
	GITLAB_OPEN_WORK,
	MANY_REVIEW_REQUESTS,
	NOTHING_OPEN,
	ONLY_WAITING,
	OPEN_WORK,
} from "@/stories/activity-story-data";
import { withProvider, withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { OpenWorkSections } from "./OpenWorkSections";

/**
 * Open work grouped by the action it needs, as GitHub's pull request inbox and GitLab's merge
 * request homepage group it. A review request other reviewers already settled is not work to do,
 * so it waits folded away with the rest of what waits on someone else — reversibly, with no setting.
 */
const meta = preview.meta({
	component: OpenWorkSections,
	decorators: [
		// The two sections are siblings on the Activity page, which spaces them.
		(Story) => (
			<PageLayout className="space-y-8">
				<Story />
			</PageLayout>
		),
		withStandardPage,
	],
	tags: ["autodocs"],
	args: {
		state: { status: "ready", openWork: OPEN_WORK, login: ada.login },
		providerType: "GITHUB",
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		// Only what needs Ada is open: a request, what was returned to her, what is approved.
		const [requested, returned, approved, ...rest] = canvas.getAllByRole("heading", { level: 3 });
		await expect(requested).toHaveAccessibleName("Review requested 2");
		await expect(returned).toHaveAccessibleName("Returned to you 2");
		await expect(approved).toHaveAccessibleName("Approved 1");
		await expect(rest).toEqual([]);
		// A subsection at the one weight every layer 1 subsection uses (`Section size="sm"`).
		await expect(requested).toHaveStyle({ fontWeight: "500" });
		// Approved and requested on one pull request of six reviewers: four faces, then the rest.
		const reviewers = canvas.getAllByRole("list", { name: "Reviewers" });
		await expect(reviewers.some((list) => list.textContent.includes("+2"))).toBe(true);
		await expect(canvas.getByRole("img", { name: "Bob Brenner requested changes" })).toBeVisible();
		// What waits on others is folded, with its count, until asked for.
		const waiting = canvas.getByRole("button", { name: /Waiting on others/u });
		await expect(waiting).toHaveAccessibleName("Waiting on others · 7");
		await expect(waiting).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(waiting);
		await expect(
			canvas.getByRole("heading", { name: /Covered by other reviewers/u }),
		).toBeVisible();
		await expect(canvas.getByRole("heading", { name: /Drafts/u })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Requested from your team 2" })).toBeVisible();
		// A request Ada already approved, still listed as GitLab lists it, waits as hers done.
		await expect(canvas.getByRole("heading", { name: "Reviewed by you 1" })).toBeVisible();
	},
});

const onReviewNow = fn();

/**
 * In a workspace that reviews practices, Ada can ask for a review of her own pull requests and
 * the issues assigned to her; a request to review someone else's work offers none.
 */
export const ReviewNow = meta.story({
	args: { reviewNow: { onReviewNow, requesting: new Set([104]) } },
	play: async ({ canvas, userEvent }) => {
		// Her three own pull requests returned or approved and her other assigned issue; the two
		// review requests shown above them offer none, and the issue being asked about waits.
		await expect(canvas.getAllByRole("button", { name: /^Request review/u })).toHaveLength(4);
		await expect(
			canvas.getByRole("button", { name: "Requesting review…: Hephaestus #1374" }),
		).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(canvas.getByRole("button", { name: "Request review: Hephaestus #2301" }));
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
			login: ada.login,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Showing the 2 most recently updated of your teams’ review requests."),
		).toBeVisible();
	},
});

/**
 * Nothing needs Ada; what she has open waits on reviewers, and the one request is covered. The
 * server can leave out a repository that it cannot confirm, so the line below says what is listed.
 */
export const NothingNeedsYou = meta.story({
	args: { state: { status: "ready", openWork: ONLY_WAITING, login: ada.login } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs you")).toBeVisible();
		await expect(
			canvas.getByText(
				"Hephaestus lists only work in repositories that it can confirm you may read.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Waiting on others/u })).toHaveAccessibleName(
			"Waiting on others · 3",
		);
		await expect(canvas.getByText("No assigned issues to show")).toBeVisible();
	},
});

export const NothingOpen = meta.story({
	args: { state: { status: "ready", openWork: NOTHING_OPEN, login: ada.login } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs you")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: /Waiting on others/u }),
		).not.toBeInTheDocument();
	},
});

/** The server lists the most recently updated requests and says there are more; one line says so. */
export const MoreThanListed = meta.story({
	args: { state: { status: "ready", openWork: MANY_REVIEW_REQUESTS, login: ada.login } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Review requested 8" })).toBeVisible();
		await expect(
			canvas.getByText("Showing the 8 most recently updated of your review requests."),
		).toBeVisible();
	},
});

export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		state: { status: "ready", openWork: GITLAB_OPEN_WORK, login: ada.login },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/^pipelines !\d+$/u).length).toBeGreaterThan(0);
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
