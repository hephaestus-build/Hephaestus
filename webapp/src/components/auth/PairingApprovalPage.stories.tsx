import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";
import { expectNoPageOverflow } from "@/stories/reflow";

import { minutesAfter, minutesBefore } from "@/stories/story-clock";

import { PairingApprovalPage, type PairingRequestView } from "./PairingApprovalPage";

const maple = {
	workspaceSlug: "project-week",
	workspaceName: "Project Week",
	teamId: "6d1f7c2e-0000-4000-8000-000000000001",
	teamName: "Team Maple",
};
const birch = {
	workspaceSlug: "project-week",
	workspaceName: "Project Week",
	teamId: "6d1f7c2e-0000-4000-8000-000000000002",
	teamName: "Team Birch",
};

const request: PairingRequestView = {
	pairingId: "4b8f0c1e-0000-4000-8000-000000000001",
	hostKind: "FIGJAM",
	createdAt: minutesBefore(1),
	expiresAt: minutesAfter(4),
	codeChoices: ["BCDFGHJK", "LMNPQRST", "VWXZBCDF"],
	teams: [maple, birch],
};

const onApprove = fn();
const onRefuse = fn();
const ready = { step: "request", request, onApprove, onRefuse } as const;

const meta = preview.meta({
	component: PairingApprovalPage,
	parameters: { layout: "fullscreen" },
	args: { state: ready },
	tags: ["autodocs"],
});

/**
 * The request names the editor and its times. Approve waits for the code that the editor shows and a
 * team project, then sends both.
 */
export const Request = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("heading", { name: "The Figma plugin in FigJam asks to connect" }),
		).toHaveFocus();
		const approve = canvas.getByRole("button", { name: "Approve" });
		await expect(approve).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "Team Birch" }));
		await expect(approve).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "LMNP-QRST" }));
		await userEvent.click(approve);
		await expect(onApprove).toHaveBeenCalledWith({ team: birch, userCode: "LMNPQRST" });
	},
});

/** A different request starts again with no code chosen: a code from the last one is never sent. */
export const NextRequest = meta.story({
	args: { state: { ...ready, request: { ...request, teams: [maple] } } },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<PairingApprovalPage
					{...args}
					state={
						updated && args.state.step === "request"
							? {
									...args.state,
									request: {
										...args.state.request,
										pairingId: "4b8f0c1e-0000-4000-8000-000000000002",
										codeChoices: ["CDFGHJKL", "MNPQRSTV", "WXZBCDFG"],
									},
								}
							: args.state
					}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "BCDF-GHJK" }));
		await expect(canvas.getByRole("button", { name: "Approve" })).toBeEnabled();
		await userEvent.click(canvas.getByRole("button", { name: "Apply update" }));
		await expect(canvas.getByRole("radio", { name: "CDFG-HJKL" })).not.toBeChecked();
		await expect(canvas.getByRole("button", { name: "Approve" })).toBeDisabled();
	},
});

/** With one team project, it is chosen already; the code is never chosen for the member. */
export const OneTeam = meta.story({
	args: { state: { ...ready, request: { ...request, hostKind: "FIGMA_DESIGN", teams: [maple] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "Team Maple" })).toBeChecked();
		for (const code of ["BCDF-GHJK", "LMNP-QRST", "VWXZ-BCDF"]) {
			await expect(canvas.getByRole("radio", { name: code })).not.toBeChecked();
		}
		await expect(canvas.getByRole("button", { name: "Approve" })).toBeDisabled();
	},
});

/** A member in no team project can only decline, and learns where a team comes from. */
export const NoTeam = meta.story({
	args: { state: { ...ready, request: { ...request, teams: [] } } },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText(/Ask a workspace admin for the team project’s join link\./u),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Approve" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Decline" }));
		await expect(onRefuse).toHaveBeenCalled();
	},
});

/** The request ended while the page was open: the notice is announced and nothing can be answered. */
export const Ended = meta.story({
	args: {
		state: {
			...ready,
			request: { ...request, createdAt: minutesBefore(6), expiresAt: minutesBefore(1) },
		},
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => <PairingApprovalPage {...args} state={updated ? args.state : ready} />}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "This request has ended", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.queryByRole("button", { name: "Approve" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Decline" })).toBeNull();
	},
});

/** Approval is on its way: a second press sends nothing. */
export const Approving = meta.story({
	args: { state: { ...ready, pending: "approve" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Approve" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Decline" })).toBeDisabled();
		await expect(canvas.getByRole("radio", { name: "Team Maple" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** 401: the account is not active. */
export const AccountNotActive = meta.story({
	args: { state: { ...ready, refusal: { reason: "ACCOUNT_NOT_ACTIVE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your account cannot connect an editor")).toBeVisible();
	},
});

/**
 * 404 after an answer: the code did not match, the request ended, or the member cannot use that team
 * project. The server gives one answer for all of them, so the page offers nothing more.
 */
export const PairingUnavailable = meta.story({
	args: { state: { ...ready, refusal: { reason: "PAIRING_UNAVAILABLE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This request could not be answered")).toBeVisible();
		await expect(canvas.queryByText(/ends the request/u)).toBeNull();
		await expect(canvas.queryByRole("radio", { name: "Team Maple" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Approve" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Decline" })).toBeNull();
	},
});

/** 429 after too many wrong codes, with the time from `Retry-After`. */
export const AttemptLimit = meta.story({
	args: {
		state: { ...ready, refusal: { reason: "ATTEMPT_LIMIT", retryAt: minutesAfter(10) } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Too many wrong codes")).toBeVisible();
		await expect(canvas.getByText(/^Try again after /u)).toBeVisible();
	},
});

/** 429 without a time. */
export const RateLimited = meta.story({
	args: { state: { ...ready, refusal: { reason: "RATE_LIMITED" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Too many requests")).toBeVisible();
		await expect(canvas.getByText("Try again later.")).toBeVisible();
	},
});

/** Error after an answer: it did not arrive, so the member can send it again. */
export const AnswerFailed = meta.story({
	args: { state: { ...ready, refusal: { reason: "FAILED" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not send your answer")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Decline" })).toBeEnabled();
	},
});

/** Loading: the page reads the request. */
export const Loading = meta.story({
	args: { state: { step: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Connect an editor" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** Error: the request could not be read. */
const onRetry = fn();

export const LoadError = meta.story({
	args: { state: { step: "error", error: new Error("Network error"), pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load this request")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry|try again/iu }));
		await expect(onRetry).toHaveBeenCalled();
	},
});

/** Empty: the address names no request, so the page points back to the editor. */
export const NoRequest = meta.story({
	args: { state: { step: "no-request" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Start from the editor")).toHaveFocus();
	},
});

/** No pending request has this id. */
export const Unavailable = meta.story({
	args: { state: { step: "unavailable" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This request is no longer open")).toHaveFocus();
	},
});

/** Approved: the page says what the browser knows, and the editor connects when it picks up the approval. */
export const Approved = meta.story({
	args: { state: { step: "approved", hostKind: "FIGJAM", teamName: "Team Maple" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Request approved for Team Maple")).toHaveFocus();
		await expect(canvas.getByText(/Return to the Figma plugin in FigJam/u)).toBeVisible();
		await expect(canvas.queryByText(/within a few seconds/u)).toBeNull();
		await expect(canvas.getByText(/under Connected editors/u)).toBeVisible();
	},
});

/** Declined: the editor's next check finds no request. */
export const Declined = meta.story({
	args: { state: { step: "refused", hostKind: "APOLLON" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Request declined")).toHaveFocus();
		await expect(canvas.getByText(/The Apollon editor cannot use this request/u)).toBeVisible();
	},
});

/** At 320 px the codes stack, and nothing is wider than the screen. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByRole("radio", { name: "VWXZ-BCDF" })).toBeVisible();
	},
});
