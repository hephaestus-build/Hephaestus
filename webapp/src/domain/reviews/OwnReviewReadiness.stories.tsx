import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type { MemberReviewReadiness } from "@/api/types.gen";
import { firstReviewLinks } from "@/domain/items/first-review-links";
import { expectNoPageOverflow } from "@/stories/reflow";

import { OwnReviewReadiness } from "./OwnReviewReadiness";

const blocked = (blocker: MemberReviewReadiness["blocker"]) => ({ blocker, events: [] });
const links = (isAdmin: boolean) =>
	firstReviewLinks({ workspaceSlug: "acme", isAdmin, returnTo: "/w/acme/profile" });

const meta = preview.meta({
	component: OwnReviewReadiness,
	parameters: { layout: "padded" },
	args: {
		workspaceName: "Acme",
		readiness: { blocker: null, events: ["pull_request.opened", "pull_request.review_submitted"] },
		reviewed: false,
		...links(false),
	},
	argTypes: {
		aiChoiceLink: { control: false },
		requestReviewLink: { control: false },
		connectAccountLink: { control: false },
		adminLinks: { control: false },
	},
});

/** Before the first review: what starts one. It promises none, because the settings also decide. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review of your work yet")).toBeVisible();
		await expect(canvas.getByText("you submit a review")).toBeVisible();
	},
});

/** Reviews of the reader's work run, so there is nothing to say. */
export const Reviewed = meta.story({
	args: { reviewed: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.queryByText(/review/iu)).toBeNull();
	},
});

/** The reader's own choice comes with the way to change it, also beside feedback from earlier reviews. */
export const NoAi = meta.story({
	args: { readiness: blocked("NO_AI"), reviewed: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus does not review your work here")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Change your AI choice" })).toBeVisible();
	},
});

/** Only an admin can add a model, so a member gets no link. */
export const NoModel = meta.story({
	args: { readiness: blocked("NO_MODEL") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No review model is ready for your work")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const NoModelForAnAdmin = meta.story({
	args: { readiness: blocked("NO_MODEL"), ...links(true) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "setup summary" })).toBeVisible();
	},
});

/** Requests start the reviews here. Before the first one, the page leads to the reader's work. */
export const OnRequestOnly = meta.story({
	args: { readiness: blocked("ON_REQUEST_ONLY") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews here start only on request")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Choose work for review" })).toBeVisible();
	},
});

/** After a review, this is no fault and the page stays quiet. */
export const OnRequestOnlyReviewed = meta.story({
	args: { readiness: blocked("ON_REQUEST_ONLY"), reviewed: true },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Reviews here start only on request")).toBeNull();
	},
});

/** No account changes it for a hidden member, so the text names who can, and there is no button. */
export const HiddenMember = meta.story({
	args: { readiness: blocked("NOT_ELIGIBLE"), hidden: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You are hidden from workspace activity")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const OnAPhone = meta.story({
	args: { workspaceName: "Interdisciplinary software engineering project course, winter term" },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
