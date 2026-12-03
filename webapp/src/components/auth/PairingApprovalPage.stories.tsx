import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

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
	hostKind: "FIGJAM",
	createdAt: minutesBefore(1),
	expiresAt: minutesAfter(4),
	teams: [maple, birch],
};

const meta = preview.meta({
	component: PairingApprovalPage,
	parameters: { layout: "fullscreen" },
	args: { state: { step: "code", looking: false, onLookup: fn() } },
	tags: ["autodocs"],
});

const onLookup = fn();
const onApprove = fn();
const onRefuse = fn();
const onRestart = fn();

/** Empty: the page opens with an empty field. The editor never puts the code in the address. */
export const Empty = meta.story({
	args: { state: { step: "code", looking: false, onLookup } },
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Code" });
		await expect(field).toHaveValue("");
		await userEvent.type(field, "bcdf ghjk");
		await userEvent.click(canvas.getByRole("button", { name: "Continue" }));
		await expect(onLookup).toHaveBeenCalledWith("BCDFGHJK");
	},
});

/** A typing error is caught before it reaches the server, so it costs no attempt. */
export const NotACode = meta.story({
	args: { state: { step: "code", looking: false, onLookup } },
	play: async ({ canvas }) => {
		onLookup.mockClear();
		await userEvent.type(canvas.getByRole("textbox", { name: "Code" }), "ABCD-1234");
		await userEvent.click(canvas.getByRole("button", { name: "Continue" }));
		await expect(canvas.getByRole("alert")).toHaveTextContent("This is not a code from an editor");
		await expect(onLookup).not.toHaveBeenCalled();
	},
});

/** Loading: the server looks for the request. */
export const LookingUp = meta.story({
	args: { state: { step: "code", looking: true, onLookup } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Continue" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A wrong code (404). It counts against the account's attempt limit. */
export const CodeUnknown = meta.story({
	args: { state: { step: "code", looking: false, refusal: { reason: "CODE_UNKNOWN" }, onLookup } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("No open request has this code");
		await expect(canvas.getByRole("textbox", { name: "Code" })).toHaveAttribute(
			"aria-invalid",
			"true",
		);
	},
});

/** Too many wrong codes (429), with the time from `Retry-After`. */
export const AttemptLimit = meta.story({
	args: {
		state: {
			step: "code",
			looking: false,
			refusal: { reason: "ATTEMPT_LIMIT", retryAt: minutesAfter(10) },
			onLookup,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			/Too many wrong codes\. Try again after/u,
		);
	},
});

/** Too many requests (429) without a time. */
export const RateLimited = meta.story({
	args: { state: { step: "code", looking: false, refusal: { reason: "RATE_LIMITED" }, onLookup } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			"Too many requests. Try again later.",
		);
	},
});

/** Error: an answer the page cannot name, such as a lost connection. */
export const LookupFailed = meta.story({
	args: { state: { step: "code", looking: false, refusal: { reason: "FAILED" }, onLookup } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not check this code");
	},
});

const ready = { step: "request", request, onApprove, onRefuse, onRestart } as const;

/** The request names the editor and its times. Approve waits until the member chooses a team project. */
export const Request = meta.story({
	args: { state: ready },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "The Figma plugin in FigJam asks to connect" }),
		).toHaveFocus();
		const approve = canvas.getByRole("button", { name: "Approve" });
		await expect(approve).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "Team Birch" }));
		await userEvent.click(approve);
		await expect(onApprove).toHaveBeenCalledWith(birch);
	},
});

/** With one team project, it is chosen already. */
export const OneTeam = meta.story({
	args: { state: { ...ready, request: { ...request, hostKind: "FIGMA_DESIGN", teams: [maple] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "Team Maple" })).toBeChecked();
		await expect(canvas.getByRole("button", { name: "Approve" })).toBeEnabled();
	},
});

/** A member in no team project can only refuse, and learns where a team comes from. */
export const NoTeam = meta.story({
	args: { state: { ...ready, request: { ...request, teams: [] } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You are not in a team project")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Approve" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Refuse" })).toBeEnabled();
	},
});

/** The request ended while the page was open: nothing can be approved. */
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
	play: async ({ canvas }) => {
		await expectAlertUpdate(canvas, "This request has ended", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.queryByRole("button", { name: "Approve" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Type another code" }));
		await expect(onRestart).toHaveBeenCalled();
	},
});

/** Approval is on its way. */
export const Approving = meta.story({
	args: { state: { ...ready, pending: "approve" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Refuse" })).toBeDisabled();
	},
});

/** 401: the account is not active. */
export const AccountNotActive = meta.story({
	args: { state: { ...ready, refusal: "ACCOUNT_NOT_ACTIVE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your account cannot connect an editor")).toBeVisible();
	},
});

/** 404: the request is no longer open, or the member left the team project. */
export const PairingUnavailable = meta.story({
	args: { state: { ...ready, refusal: "PAIRING_UNAVAILABLE" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This request is no longer open")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Type another code" })).toBeVisible();
	},
});

/** Error: the answer did not arrive. The member can send it again. */
export const AnswerFailed = meta.story({
	args: { state: { ...ready, refusal: "FAILED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not send your answer")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Refuse" })).toBeEnabled();
	},
});

/** Approved: the member goes back to the editor, and learns where to end the connection. */
export const Approved = meta.story({
	args: { state: { step: "approved", hostKind: "FIGJAM", teamName: "Team Maple" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Connected to Team Maple")).toHaveFocus();
		await expect(canvas.getByText(/under Connected editors/u)).toBeVisible();
	},
});

/** Refused: the editor's next check finds no request. */
export const Refused = meta.story({
	args: { state: { step: "refused", hostKind: "APOLLON" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Request refused")).toHaveFocus();
		await expect(canvas.getByText(/The Apollon editor cannot use this request/u)).toBeVisible();
	},
});
