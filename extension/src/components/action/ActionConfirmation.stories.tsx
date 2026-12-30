import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { mergeRequest } from "@/integrations/gitlab/components/states";
import { ActionConfirmation } from "~/components/action/ActionConfirmation";
import { GITLAB_ITEM, READY, READY_ON_GITHUB } from "~/components/report/fixtures";
import type { ActionPreview } from "~/shared/review-actions";
import { expectNoHorizontalOverflow } from "~/stories/reflow";

const REQUEST: ActionPreview = {
	action: { kind: "request-review" },
	instanceHost: "hephaestus.build",
	workspace: READY.workspace,
	reference: READY_ON_GITHUB.item.reference,
};

/** The extension's own confirmation window, which a provider page can neither frame nor cover. */
const meta = preview.meta({
	component: ActionConfirmation,
	tags: ["autodocs"],
	parameters: { layout: "fullscreen" },
	args: { state: { status: "ready", preview: REQUEST }, onConfirm: fn(), onClose: fn() },
});

export const RequestReview = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent(
			"Request a practice review",
		);
		await expect(canvas.getByText("HephaestusTest/lifecycle-validation#1")).toBeVisible();
		await expect(canvas.getByText("github.com")).toBeVisible();
		await expect(canvas.getByText("Add admin API")).toBeVisible();
		await expect(canvas.getByText(/hephaestus\.build/u)).toBeVisible();
		await expect(
			canvas.getByText(/reviews this pull request against the practices/u),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Request review" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(args.onClose).toHaveBeenCalledOnce();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Sending = meta.story({
	args: { state: { status: "sending", preview: REQUEST } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Requesting review…" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

export const Requested = meta.story({
	args: {
		state: {
			status: "done",
			preview: REQUEST,
			outcome: { kind: "request-review", status: "SUBMITTED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Review requested" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Request review" })).toBeNull();
	},
});

/** A 200 that started nothing is the server's answer, in its own words, not an error to retry. */
export const RequestRefusedByServer = meta.story({
	args: {
		state: {
			status: "done",
			preview: REQUEST,
			outcome: {
				kind: "request-review",
				status: "REFUSED",
				reasonDescription: "A review of this work was already requested a short time ago.",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "No review started" })).toHaveTextContent(
			"already requested a short time ago",
		);
		await expect(canvas.queryByRole("button", { name: /Retry|Request review/u })).toBeNull();
	},
});

/**
 * A newer server can answer with a status that this version does not know. The window claims neither
 * a started nor a refused review, and offers no second request.
 */
export const AnswerNotRecognized = meta.story({
	args: {
		state: {
			status: "done",
			preview: REQUEST,
			outcome: { kind: "request-review", status: "UNRECOGNIZED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Answer not recognized" })).toHaveTextContent(
			"Reload the page to see whether a review started.",
		);
		await expect(canvas.queryByRole("button", { name: /Retry|Request review/u })).toBeNull();
	},
});

/** Refused before anything was sent: the reader may no longer ask, and nothing changed. */
export const RefusedBeforeSending = meta.story({
	args: {
		state: {
			status: "refused",
			preview: { ...REQUEST, reference: READY.item.reference },
			message: "Your account cannot request a review of this work.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Nothing was changed" })).toHaveTextContent(
			"cannot request a review",
		);
	},
});

/** No answer came back: say so, and offer no second try from here. */
export const OutcomeUnknown = meta.story({
	args: { state: { status: "unknown", preview: REQUEST } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("status", { name: "No answer from Hephaestus" }),
		).toHaveTextContent("may or may not have gone through");
		await expect(canvas.queryByRole("button", { name: /Request review|Retry/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Close" })).toBeVisible();
	},
});

export const NoLongerValid = meta.story({
	args: {
		state: {
			status: "invalid",
			message:
				"This confirmation is no longer valid. Start again from the practice review on the page.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Nothing to confirm");
	},
});

export const Narrow = meta.story({
	parameters: { reflow: true },
	play: async ({ canvasElement }) => {
		await expectNoHorizontalOverflow(canvasElement);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const OnGitLab = meta.story({
	args: {
		state: {
			status: "ready",
			preview: {
				...REQUEST,
				reference: {
					...GITLAB_ITEM.reference,
					state: { code: "OPEN", name: "Open" },
					traits: [{ code: "DRAFT", name: "Draft" }],
				},
			},
		},
	},
	play: async ({ canvas }) => {
		const work = canvas.getByText("course.fixture.invalid/workshop/demo!1");
		await expect(work).toBeVisible();
		await waitFor(async () =>
			expect(work.previousElementSibling).toHaveClass(mergeRequest.OPEN.ink),
		);
		await expect(canvas.getByText("gitlab.fixture.invalid")).toBeVisible();
		await expect(canvas.getByText("GitLab")).toBeVisible();
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText("Draft")).toBeVisible();
		await expect(
			canvas.getByText(/reviews this merge request against the practices/u),
		).toBeVisible();
	},
});

export const Removed = meta.story({
	args: {
		state: {
			status: "refused",
			preview: {
				...REQUEST,
				reference: {
					...GITLAB_ITEM.reference,
					availability: "REMOVED",
					place: { availability: "UNAVAILABLE" },
					url: undefined,
				},
			},
			message: "This work is no longer available for review.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Removed")).toBeVisible();
		await expect(canvas.getByText("!1")).toBeVisible();
		await expect(canvas.queryByText(/workshop\/demo/u)).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const Unavailable = meta.story({
	args: {
		state: {
			status: "ready",
			preview: { ...REQUEST, reference: { availability: "UNAVAILABLE" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Work unavailable")).toBeVisible();
		await expect(canvas.queryByText("Add admin API")).toBeNull();
		await expect(canvas.queryByText("github.com")).toBeNull();
	},
});
