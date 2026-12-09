import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { storySessions } from "@/stories/sessions-story-mock-data";
import { Stateful } from "@/stories/stateful";
import { deferred } from "@/test/async";

import { SessionsSection, type SessionsSectionProps, type SessionsState } from "./SessionsSection";

const ready: Extract<SessionsState, { status: "ready" }> = {
	status: "ready",
	sessions: storySessions,
	revokingSessionIds: new Set<string>(),
	revokingOthers: false,
	onRevoke: fn(),
	onRevokeOthers: fn(),
};

const meta = preview.meta({
	component: SessionsSection,
	parameters: { layout: "centered" },
	args: { state: ready },
	tags: ["autodocs"],
});

/** The current device, two other browsers and a browser extension. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("listitem", { name: "Browser extension in Chrome on macOS" }),
		).toBeVisible();
		const current = canvas.getByRole("listitem", { name: "Chrome on macOS" });
		await expect(within(current).getByText("This device")).toBeVisible();
		await expect(within(current).getByRole("button", { name: "Current session" })).toBeDisabled();
		await expect(canvas.getByRole("listitem", { name: "MCP client" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Sign out 4 other sessions" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Sign out 4 other sessions" })).toHaveAttribute(
			"data-agent-confirm",
			"Signs every other session out of your account after you confirm.",
		);
		await expect(canvas.getByRole("button", { name: "Sign out Firefox on Linux" })).toHaveAttribute(
			"data-agent-confirm",
			"Signs Firefox on Linux out of your account.",
		);
	},
});

/** Only the session being revoked waits; every other row stays actionable. */
export const Revoking = meta.story({
	args: { state: { ...ready, revokingSessionIds: new Set(["sess-other-002"]) } },
	play: async ({ canvas }) => {
		const revoking = canvas.getByRole("listitem", { name: "Firefox on Linux" });
		await expect(
			within(revoking).getByRole("button", { name: "Sign out Firefox on Linux" }),
		).toHaveAttribute("aria-disabled", "true");
		const other = canvas.getByRole("listitem", { name: "Safari on iOS" });
		await expect(
			within(other).getByRole("button", { name: "Sign out Safari on iOS" }),
		).toBeEnabled();
	},
});

type ReadySessions = Extract<SessionsSectionProps["state"], { status: "ready" }>;

const readySessions: ReadySessions = {
	status: "ready",
	sessions: storySessions,
	revokingSessionIds: new Set<string>(),
	revokingOthers: false,
	onRevoke: fn(),
	onRevokeOthers: fn(),
};

/**
 * The route's answer to a sign-out. A play settles it only after it has checked the sign-out in
 * flight, so that check never races a timer.
 */
let signOutAnswer = deferred();
const awaitSignOutAnswer = () => {
	signOutAnswer = deferred();
};

/** The route's part: a sign-out runs, then the sessions are read again without the ones that ended. */
function SessionsThatEnd({ state }: { state: ReadySessions }) {
	return (
		<Stateful initial={state}>
			{(current, set) => (
				<SessionsSection
					state={{
						...current,
						onRevoke: (sessionId) => {
							state.onRevoke(sessionId);
							set({
								...current,
								revokingSessionIds: new Set([...current.revokingSessionIds, sessionId]),
							});
							void signOutAnswer.promise.then(() => {
								set({
									...current,
									revokingSessionIds: new Set<string>(),
									sessions: current.sessions.filter((session) => session.sessionId !== sessionId),
								});
							});
						},
						onRevokeOthers: () => {
							state.onRevokeOthers();
							set({ ...current, revokingOthers: true });
							void signOutAnswer.promise.then(() => {
								set({
									...current,
									revokingOthers: false,
									sessions: current.sessions.filter((session) => session.current),
								});
							});
						},
					}}
				/>
			)}
		</Stateful>
	);
}

/**
 * Signing out the other sessions from the keyboard. Escape closes only the confirmation. A confirmed
 * sign-out keeps focus on the action while it runs. Then the action and its dialog leave with the
 * sessions, and focus goes to the section's heading, not to the page.
 */
export const SignOutOthersByKeyboard = meta.story({
	args: { state: readySessions },
	parameters: { chromatic: { disableSnapshot: true } },
	beforeEach: awaitSignOutAnswer,
	render: () => <SessionsThatEnd state={readySessions} />,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Sign out 4 other sessions" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("alertdialog", {
			name: "Sign out of 4 other sessions?",
		});
		const cancel = within(dialog).getByRole("button", { name: "Cancel" });
		await waitFor(async () => expect(cancel).toHaveFocus());
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () => expect(trigger).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		const again = await screen.findByRole("alertdialog");
		await waitFor(async () =>
			expect(within(again).getByRole("button", { name: "Cancel" })).toHaveFocus(),
		);
		await userEvent.tab();
		const confirm = within(again).getByRole("button", { name: "Sign out other sessions" });
		await expect(confirm).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(readySessions.onRevokeOthers).toHaveBeenCalledOnce();
		await expect(confirm).toHaveFocus();
		signOutAnswer.resolve();

		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Active sessions" })).toHaveFocus(),
		);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
	},
});

/** One session signed out from the keyboard: when its row leaves, focus goes to the heading. */
export const SignOutOneByKeyboard = meta.story({
	args: { state: readySessions },
	parameters: { chromatic: { disableSnapshot: true } },
	beforeEach: awaitSignOutAnswer,
	render: () => <SessionsThatEnd state={readySessions} />,
	play: async ({ canvas, userEvent }) => {
		const signOut = canvas.getByRole("button", { name: "Sign out Firefox on Linux" });
		signOut.focus();
		await userEvent.keyboard("{Enter}");
		await expect(readySessions.onRevoke).toHaveBeenCalledWith("sess-other-002");
		await expect(signOut).toHaveAttribute("aria-disabled", "true");
		await expect(signOut).toHaveFocus();
		signOutAnswer.resolve();
		await waitFor(async () =>
			expect(canvas.queryByRole("listitem", { name: "Firefox on Linux" })).toBeNull(),
		);
		await expect(canvas.getByRole("heading", { name: "Active sessions" })).toHaveFocus();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading sessions…" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByText("No active sessions found.")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** No other device to sign out, so there is no button for it. */
export const Empty = meta.story({
	args: { state: { ...ready, sessions: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No active sessions found.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A later read failed: the last list that loaded stays, with the failure and Retry above it. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready,
			refreshError: { error: new Error("Network error"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh your sessions")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByRole("listitem", { name: "MCP client" })).toBeVisible();
	},
});

export const ErrorState = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: { detail: "The session store is unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load your sessions");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});
