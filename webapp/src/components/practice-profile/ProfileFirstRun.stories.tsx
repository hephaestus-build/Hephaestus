import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { MemberReviewReadiness } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { WorkProviderContext } from "@/lib/work-provider-context";
import { pullRequest } from "@/stories/practice-profile-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { firstRunLinks } from "./first-run-links";

import { ProfileFirstRun } from "./ProfileFirstRun";

const READY: MemberReviewReadiness = {
	blocker: null,
	events: [
		"scm.pull_request.opened",
		"scm.pull_request.ready",
		"scm.pull_request_review.submitted",
	],
	approvalBeforePosting: false,
};

const blocked = (blocker: MemberReviewReadiness["blocker"]): MemberReviewReadiness => ({
	...READY,
	blocker,
});

const WORKSPACE = "intro-course";
const RETURN_TO = `/w/${WORKSPACE}/practice-profile`;

/** What the route passes a member: the same factory that the Practice profile and Get started use. */
const MEMBER_LINKS = firstRunLinks({
	workspaceSlug: WORKSPACE,
	isAdmin: false,
	returnTo: RETURN_TO,
});

/** What the route adds for a reader who administers the workspace. */
const { adminLinks: ADMIN_LINKS } = firstRunLinks({
	workspaceSlug: WORKSPACE,
	isAdmin: true,
	returnTo: RETURN_TO,
});

const SETUP_SUMMARY_HREF = `/w/${WORKSPACE}/admin/settings`;
const REVIEW_SCOPE_HREF = `/w/${WORKSPACE}/admin/practices/review?section=automated-review`;
const ACTIVITY_HREF = `/w/${WORKSPACE}/activity`;
const AI_CHOICE_HREF = `/w/${WORKSPACE}/onboarding?returnTo=${RETURN_TO}`;

/**
 * What the Practice profile says while the reader has no feedback, chosen from the server's word:
 * why no review can run, a first review under way, or what starts one.
 */
const meta = preview.meta({
	component: ProfileFirstRun,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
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
		await expect(canvas.getByText("No review of your work yet")).toBeVisible();
		await expect(canvas.getByText("A review of your work can start when:")).toBeVisible();
		await expect(canvas.getByText(/ready for review$/u)).toBeVisible();
		await expect(canvas.getByText(/also depends on the repository/u)).toBeVisible();
		await expect(canvas.getByText("you submit a review")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "See what this workspace reviews" }),
		).toBeVisible();
		await expect(canvas.queryByText(/approves feedback/u)).toBeNull();
	},
});

/** Where an admin approves feedback first, the page says so about the workspace, never about an item. */
export const ApprovalBeforePosting = meta.story({
	args: { readiness: { ...READY, approvalBeforePosting: true } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"In Intro course, a workspace admin approves feedback before it is posted on your work.",
			),
		).toBeVisible();
	},
});

/** An event this build does not know says nothing, rather than its wire name. */
export const UnknownEventsOnly = meta.story({
	args: { readiness: { ...READY, events: ["scm.release.published"] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("A review of your work can start when:")).toBeNull();
		await expect(canvas.queryByText(/scm\./u)).toBeNull();
	},
});

export const FirstReviewWaiting = meta.story({
	args: {
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000101",
			at: minutesBefore(3),
			item: pullRequest(12),
			status: "QUEUED",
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
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is running")).toBeVisible();
		await expect(
			canvas.getByText(/appears on your Practice profile when it finishes/u),
		).toBeVisible();
		await expect(canvas.getByRole("link", { name: /#12/u })).toHaveAttribute(
			"href",
			pullRequest(12).url ?? "",
		);
	},
});

/**
 * A review someone asked for runs in a workspace that starts none by itself: the review under way
 * speaks, not the reason no automatic review starts.
 */
/** While a first review runs where an admin approves feedback first, the page says so. */
/** Between two attempts on a slow provider: it moved on, so it does not read as waiting to start. */
export const FirstReviewContinuing = meta.story({
	args: {
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000103",
			at: minutesBefore(40),
			item: pullRequest(12),
			status: "QUEUED",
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

export const FirstReviewRunningWithApproval = meta.story({
	args: {
		readiness: { ...READY, approvalBeforePosting: true },
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000104",
			at: minutesBefore(1),
			item: pullRequest(12),
			status: "RUNNING",
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is running")).toBeVisible();
		await expect(canvas.getByText(/a workspace admin approves feedback/u)).toBeVisible();
	},
});

/** Reviews on request can still end in feedback that waits for approval. */
export const OnRequestOnlyWithApproval = meta.story({
	args: { readiness: { ...blocked("ON_REQUEST_ONLY"), approvalBeforePosting: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews here start only on request")).toBeVisible();
		await expect(canvas.getByText(/a workspace admin approves feedback/u)).toBeVisible();
	},
});

export const FirstReviewRunningOnRequestOnly = meta.story({
	args: {
		readiness: blocked("ON_REQUEST_ONLY"),
		activeReview: {
			reviewId: "7a1e2a3b-0000-4000-8000-000000000103",
			at: minutesBefore(1),
			item: pullRequest(12),
			status: "RUNNING",
			progress: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first review is running")).toBeVisible();
		await expect(canvas.queryByText("Reviews here start only on request")).toBeNull();
	},
});

/** A member the workspace cannot match to their work is not told that an admin left them out. */
export const NotEligible = meta.story({
	args: { readiness: blocked("NOT_ELIGIBLE") },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Hephaestus cannot match your work to you here yet"),
		).toBeVisible();
		await expect(canvas.queryByText(/admin chose/u)).toBeNull();
	},
});

/** On GitLab, the events name merge requests. */
export const GitLabWork = meta.story({
	decorators: [
		(Story) => (
			<WorkProviderContext value="GITLAB">
				<Story />
			</WorkProviderContext>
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
		readiness: { ...READY, approvalBeforePosting: true },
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

export const ChoiceRequired = meta.story({
	args: { readiness: blocked("CHOICE_REQUIRED") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Choose your AI to get reviews")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose your AI" })).toHaveAttribute(
			"href",
			AI_CHOICE_HREF,
		);
	},
});

export const NoModelForChoice = meta.story({
	args: { readiness: blocked("NO_MODEL") },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Practice reviews are not set up for your AI choice yet"),
		).toBeVisible();
	},
});

/** A reason only a workspace admin can change names them and offers a member no button or link. */
export const ReviewsOff = meta.story({
	args: { readiness: blocked("REVIEWS_OFF") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Practice reviews are off here")).toBeVisible();
		await expect(canvas.getByText(/Ask a workspace admin if you expected them\./u)).toBeVisible();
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
		await expect(
			canvas.getByRole("link", { name: "Request a review on Activity" }),
		).toHaveAttribute("href", ACTIVITY_HREF);
		await expect(canvas.getByRole("link", { name: "setup summary" })).toHaveAttribute(
			"href",
			SETUP_SUMMARY_HREF,
		);
	},
});

/** An admin without a model for their AI choice can add one from the setup summary, or change the choice. */
export const NoModelForChoiceForAdmin = meta.story({
	args: { readiness: blocked("NO_MODEL"), adminLinks: ADMIN_LINKS },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/until a workspace admin adds one/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Your AI choice" })).toHaveAttribute(
			"href",
			AI_CHOICE_HREF,
		);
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
		await expect(
			canvas.getByRole("link", { name: "Request a review on Activity" }),
		).toHaveAttribute("href", ACTIVITY_HREF);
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
