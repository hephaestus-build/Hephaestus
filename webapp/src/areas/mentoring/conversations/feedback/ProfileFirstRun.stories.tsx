import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { MemberReviewReadiness } from "@/api/types.gen";
import { firstReviewLinks } from "@/domain/items/first-review-links";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import { ProfileFirstRun } from "./ProfileFirstRun";

const READY: MemberReviewReadiness = {
	blocker: null,
	events: ["change.opened", "change.ready_for_review", "review.submitted"],
};

const blocked = (blocker: MemberReviewReadiness["blocker"]): MemberReviewReadiness => ({
	...READY,
	blocker,
});

const WORKSPACE = "intro-course";
const RETURN_TO = `/w/${WORKSPACE}/practice-profile`;

/** What the route passes a member: the same factory that the Practice profile uses. */
const MEMBER_LINKS = firstReviewLinks({
	workspaceSlug: WORKSPACE,
	isAdmin: false,
	returnTo: RETURN_TO,
});

/** What the route adds for a reader who administers the workspace. */
const { adminLinks: ADMIN_LINKS } = firstReviewLinks({
	workspaceSlug: WORKSPACE,
	isAdmin: true,
	returnTo: RETURN_TO,
});

const SETUP_SUMMARY_HREF = `/w/${WORKSPACE}/admin/settings`;
const REVIEW_SCOPE_HREF = `/w/${WORKSPACE}/admin/practices/review?section=automated-review`;
const ACTIVITY_HREF = `/w/${WORKSPACE}/work?view=yours`;
const AI_CHOICE_HREF = `/w/${WORKSPACE}/onboarding?returnTo=${RETURN_TO}`;
const CONNECTED_ACCOUNTS_HREF = "/settings/account#connected-accounts";

/**
 * What the Practice profile says while the reader has no feedback, chosen from the server's word:
 * why no review can run, a first review under way, or what starts one.
 */
const meta = preview.meta({
	component: ProfileFirstRun,
	parameters: { layout: "padded" },
	args: {
		workspaceName: "Intro course",
		readiness: READY,
		reviewed: false,
		...MEMBER_LINKS,
	},
});

/**
 * Day one: what can start a review and where its result appears, with the way to the practices. It
 * promises no review, because the repository and each practice still decide.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review recorded for your work yet")).toBeVisible();
		await expect(canvas.getByText("A review of your work can start when:")).toBeVisible();
		await expect(canvas.getByText(/ready for review$/u)).toBeVisible();
		await expect(canvas.getByText(/also depend on workspace/u)).toBeVisible();
		await expect(
			canvas.getByText(/problems with the same practice in at least two pieces of your work/u),
		).toBeVisible();
		await expect(canvas.getByText("you submit a review")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "See what this workspace reviews" }),
		).toBeVisible();
	},
});

/** A server event without a label stays visible without exposing its wire name. */
export const UnknownEventsOnly = meta.story({
	args: { readiness: { ...READY, events: ["scm.release.published"] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("another configured event occurs")).toBeVisible();
		await expect(canvas.queryByText(/scm\./u)).toBeNull();
	},
});

export const FirstReviewStopped = meta.story({
	args: {
		finishedWithoutChecks: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000101",
			at: minutesBefore(3),
			item: pullRequest(12),
			status: "FAILED",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your review stopped before the first check")).toBeVisible();
		await expect(canvas.queryByText("No review recorded for your work yet")).toBeNull();
	},
});

export const PausedAfterStoppedReview = meta.story({
	args: { ...FirstReviewStopped.input.args, readiness: blocked("WORKSPACE_INACTIVE") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews are paused in this workspace")).toBeVisible();
		await expect(canvas.queryByText("Your review stopped before the first check")).toBeNull();
	},
});

export const PartialWithoutCheck = meta.story({
	args: {
		finishedWithoutChecks: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
			at: minutesBefore(3),
			item: pullRequest(12),
			status: "PARTIAL",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Your review ended without a check about your work"),
		).toBeVisible();
	},
});

export const FirstReviewWaiting = meta.story({
	args: {
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000101",
			at: minutesBefore(3),
			item: pullRequest(12),
			status: "QUEUED",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is waiting to start")).toBeVisible();
		await expect(canvas.getByText(/waits for capacity/u)).toBeVisible();
	},
});

export const FirstReviewRunning = meta.story({
	args: {
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000102",
			at: minutesBefore(1),
			item: pullRequest(12),
			status: "RUNNING",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is running")).toBeVisible();
		await expect(
			canvas.getByText(/appears on your Practices page when it finishes/u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /#12/u })).toHaveAttribute(
			"href",
			pullRequest(12).reference.url ?? "",
		);
	},
});

/** Between two attempts on a slow provider: it moved on, so it does not read as waiting to start. */
export const FirstReviewContinuing = meta.story({
	args: {
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000103",
			at: minutesBefore(40),
			item: pullRequest(12),
			status: "QUEUED",
			feedbackAfterReview: null,
			progress: {
				practicesEnded: 76,
				practicesTotal: 200,
				continuing: true,
				stage: "CONTINUING",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is continuing")).toBeVisible();
		await expect(canvas.getByText(/76 of 200 practices finished/u)).toBeVisible();
		await expect(canvas.getByText(/several attempts/u)).toBeVisible();
		await expect(canvas.queryByText(/waiting to start/u)).toBeNull();
	},
});

/**
 * A review someone asked for runs in a workspace that starts none by itself: the review under way
 * speaks, not the reason no automatic review starts.
 */
export const FirstReviewRunningOnRequestOnly = meta.story({
	args: {
		readiness: blocked("ON_REQUEST_ONLY"),
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000103",
			at: minutesBefore(1),
			item: pullRequest(12),
			status: "RUNNING",
			feedbackAfterReview: null,
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is running")).toBeVisible();
		await expect(canvas.queryByText("Reviews here start only on request")).toBeNull();
	},
});

/**
 * A member the workspace cannot match to their work is not told that an admin left them out. The one
 * button leads to Connected accounts in their settings, where they link a GitHub or GitLab account.
 */
export const NotEligible = meta.story({
	args: { readiness: blocked("NOT_ELIGIBLE") },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus cannot match your work to you here yet"),
		).toBeVisible();
		await expect(canvas.queryByText(/admin chose/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: "Connect an account" })).toHaveAttribute(
			"href",
			CONNECTED_ACCOUNTS_HREF,
		);
	},
});

/**
 * The server gives a hidden member the same reason. No account changes it, so the text names the
 * cause and who can change it, and has no button.
 */
export const HiddenMember = meta.story({
	args: { readiness: blocked("NOT_ELIGIBLE"), hidden: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You are hidden from workspace activity")).toBeVisible();
		await expect(canvas.getByText(/A workspace admin hid you in Intro course\./u)).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** On GitLab, the events name merge requests. */
export const GitLabWork = meta.story({
	decorators: [
		(Story) => (
			<WorkOptionsContext
				value={[
					{
						key: "gitlab.merge_request",
						statuses: [],
						provider: "GITLAB",
						kind: "gitlab.merge_request",
						practiceKind: "change",
						group: "Code changes",
						events: [],
						roles: [],
						peopleRoles: [],
						onWork: [],
						name: { one: "merge request", many: "merge requests" },
						part: { one: "line", many: "lines" },
					},
				]}
			>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByText("you open a merge request")).toBeVisible();
	},
});

/** A long workspace name and the event list wrap at 320 px without widening the page. */
export const MobileReflow = meta.story({
	args: {
		workspaceName: "Interdisciplinary software engineering project course, winter term",
		readiness: READY,
	},
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});

/** A reason the reader can change in their AI choice comes with the way there. */
export const NoAi = meta.story({
	args: { readiness: blocked("NO_AI") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus does not review your work here")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toHaveAttribute(
			"href",
			AI_CHOICE_HREF,
		);
	},
});

/** The reader chose In-house and the workspace has only another model: both ways out are named. */
export const NoInHouseModel = meta.story({
	args: { readiness: blocked("NO_IN_HOUSE_MODEL") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No in-house model reviews your work here yet")).toBeVisible();
		await expect(canvas.getByText(/^You chose In-house\./u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toHaveAttribute(
			"href",
			AI_CHOICE_HREF,
		);
	},
});

export const NoReviewModel = meta.story({
	args: { readiness: blocked("NO_MODEL") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review model is ready for your work")).toBeVisible();
		await expect(canvas.getByText(/In a personal workspace, check your AI choice/u)).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /AI choice/u })).toBeNull();
	},
});

/** A reason only a workspace admin can change names them and offers a member no button or link. */
export const ReviewsOff = meta.story({
	args: { readiness: blocked("REVIEWS_OFF") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Practice reviews are off here")).toBeVisible();
		await expect(canvas.getByText(/Ask a workspace admin to turn reviews on\./u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** A reader who administers the workspace gets the way to the setup summary, where they can change it. */
export const ReviewsOffForAdmin = meta.story({
	args: { readiness: blocked("REVIEWS_OFF"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/You can change this in the/u)).toBeVisible();
		await expect(canvas.queryByText(/Ask a workspace admin/u)).toBeNull();
		await expect(canvas.getByRole("link", { name: "setup summary" })).toHaveAttribute(
			"href",
			SETUP_SUMMARY_HREF,
		);
	},
});

/** An admin gets both ways: asking for a review now, and the setup summary to start reviews by themselves. */
export const OnRequestOnlyForAdmin = meta.story({
	args: {
		readiness: blocked("ON_REQUEST_ONLY"),
		adminLinks: ADMIN_LINKS,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Choose work for review" })).toHaveAttribute(
			"href",
			ACTIVITY_HREF,
		);
		await expect(canvas.getByRole("link", { name: "setup summary" })).toHaveAttribute(
			"href",
			SETUP_SUMMARY_HREF,
		);
	},
});

/** An admin of a workspace without a ready review model can add one from the setup summary. */
export const NoReviewModelForAdmin = meta.story({
	args: { readiness: blocked("NO_MODEL"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Practices that need a model cannot review your work/u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: "setup summary" })).toHaveAttribute(
			"href",
			SETUP_SUMMARY_HREF,
		);
	},
});

export const NoPracticeForAdmin = meta.story({
	args: { readiness: blocked("NO_PRACTICE"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "setup summary" })).toHaveAttribute(
			"href",
			SETUP_SUMMARY_HREF,
		);
	},
});

/** The setup summary does not make a workspace active again, so an admin gets no link for it. */
export const WorkspaceInactiveForAdmin = meta.story({
	args: { readiness: blocked("WORKSPACE_INACTIVE"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews are paused in this workspace")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

/** Where reviews run only on request, the way to ask is the next step. */
export const OnRequestOnly = meta.story({
	args: {
		readiness: blocked("ON_REQUEST_ONLY"),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews here start only on request")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose work for review" })).toHaveAttribute(
			"href",
			ACTIVITY_HREF,
		);
	},
});

export const OutsideReviewScope = meta.story({
	args: { readiness: blocked("OUTSIDE_REVIEW_SCOPE") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your work is outside the review scope")).toBeVisible();
	},
});

/** The setup summary does not show the review scope, so an admin goes to the scope itself. */
export const OutsideReviewScopeForAdmin = meta.story({
	args: { readiness: blocked("OUTSIDE_REVIEW_SCOPE"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "review scope" })).toHaveAttribute(
			"href",
			REVIEW_SCOPE_HREF,
		);
	},
});

export const NoPractice = meta.story({
	args: { readiness: blocked("NO_PRACTICE") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No practice here reviews your work yet")).toBeVisible();
	},
});

export const WorkspaceInactive = meta.story({
	args: { readiness: blocked("WORKSPACE_INACTIVE") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews are paused in this workspace")).toBeVisible();
	},
});

/** A reason that only the reader can change gives an admin no admin link: their own AI choice comes first. */
export const NoAiForAdmin = meta.story({
	args: { readiness: blocked("NO_AI"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toHaveAttribute(
			"href",
			AI_CHOICE_HREF,
		);
		await expect(canvas.queryByRole("link", { name: /setup summary|review scope/u })).toBeNull();
	},
});

/** Once a review has recorded something, the page's own empty tab speaks instead. */
export const AfterFirstReview = meta.story({
	args: { reviewed: true },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.textContent.trim()).toBe("");
	},
});
