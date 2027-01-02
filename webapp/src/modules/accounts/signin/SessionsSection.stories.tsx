import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { storySessions } from "@/modules/accounts/signin/sessions-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore, hoursBefore, secondsAfter } from "@/stories/story-clock";
import { deferred } from "@/test/async";

import { SessionsSection, type SessionsState } from "./SessionsSection";

type ReadySessions = Extract<SessionsState, { status: "ready" }>;

const ready: ReadySessions = {
	status: "ready",
	sessions: storySessions,
	revokingSessionIds: new Set<string>(),
	revokingOthers: false,
	onRevoke: fn(),
	onRevokeOthers: fn(),
};

const meta = preview.meta({
	component: SessionsSection,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="mx-auto max-w-xl">
				<Story />
			</div>
		),
	],
	args: { state: ready },
});

/** The current device, two other browsers, a browser extension, an MCP client and a Figma plugin. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("listitem", { name: "Browser extension in Chrome on macOS" }),
		).toBeVisible();
		const current = canvas.getByRole("listitem", { name: "Chrome on macOS" });
		await expect(within(current).getByText("This device")).toBeVisible();
		await expect(within(current).queryByRole("button")).toBeNull();
		await expect(canvas.getByRole("listitem", { name: "MCP client" })).toBeVisible();
		const editor = canvas.getByRole("listitem", { name: "Figma plugin" });
		await expect(within(editor).getByText("Figma plugin")).toBeVisible();
		await expect(editor).toHaveTextContent("This editor calls itself ‘Ada’s Figma’");
		// The label is the editor's text: no accessible name carries it, and an agent's page tools skip it.
		await expect(
			within(editor)
				.getByText(/Ada’s Figma/u)
				.closest("[data-agent-hidden]"),
		).not.toBeNull();
		await expect(
			within(editor).getByRole("button", { name: "Sign out Figma plugin" }),
		).toBeEnabled();
		await expect(within(editor).getByText("Can submit work, read feedback")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Sign out 5 other sessions" })).toBeEnabled();
		// A session is a grant to act as the person, so page tools never see its controls (ADR 0170
		// decision 4).
		await expect(canvas.getByRole("button", { name: "Sign out 5 other sessions" })).toHaveAttribute(
			"data-agent-hidden",
		);
		await expect(canvas.getByRole("button", { name: "Sign out Firefox on Linux" })).toHaveAttribute(
			"data-agent-hidden",
		);
		await expect(
			within(editor).getByRole("button", { name: "Sign out Figma plugin" }),
		).toHaveAttribute("data-agent-hidden");
	},
});

/** Device details stay readable beside the sign-out action on a phone. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(window.innerWidth).toBe(320);
		const row = canvas.getByRole("listitem", { name: "Firefox on Linux" });
		const details = within(row).getByText(/198\.51\.100\.23/u);
		await expect(details.scrollWidth).toBeLessThanOrEqual(details.clientWidth);
		await expectNoPageOverflow();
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

/** The other sessions are signing out: the button says so at once and takes no second press. */
export const RevokingOthers = meta.story({
	args: { state: { ...ready, revokingOthers: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Signing out…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * The route's answer to a sign-out. A play settles it only after it has checked the sign-out in
 * flight, so that check never races a timer.
 */
let signOutAnswer = deferred();
const awaitSignOutAnswer = () => {
	signOutAnswer = deferred();
};

/** The route's part: a sign-out runs, then the sessions are read again without the ones that ended. */
function SessionsThatEnd({ state }: { state: SessionsState }) {
	if (state.status !== "ready") {
		return <SessionsSection state={state} />;
	}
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
 * Escape returns to the trigger. Confirming does too, while the request runs.
 * When the trigger leaves with the other sessions, focus moves to the heading.
 */
export const SignOutOthersByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	beforeEach: awaitSignOutAnswer,
	render: (args) => <SessionsThatEnd {...args} />,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Sign out 5 other sessions" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("alertdialog", {
			name: "Sign out of 5 other sessions?",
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
		await expect(ready.onRevokeOthers).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () => expect(trigger).toHaveFocus());
		await userEvent.keyboard("{Enter}");
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		signOutAnswer.resolve();

		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Sessions" })).toHaveFocus(),
		);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
	},
});

/** One session signed out from the keyboard: when its row leaves, focus goes to the heading. */
export const SignOutOneByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	beforeEach: awaitSignOutAnswer,
	render: (args) => <SessionsThatEnd {...args} />,
	play: async ({ canvas, userEvent }) => {
		const signOut = canvas.getByRole("button", { name: "Sign out Firefox on Linux" });
		signOut.focus();
		await userEvent.keyboard("{Enter}");
		await expect(ready.onRevoke).toHaveBeenCalledWith("sess-other-002");
		await expect(signOut).toHaveAttribute("aria-disabled", "true");
		await expect(signOut).toHaveFocus();
		signOutAnswer.resolve();
		await waitFor(async () =>
			expect(canvas.queryByRole("listitem", { name: "Firefox on Linux" })).toBeNull(),
		);
		await expect(canvas.getByRole("heading", { name: "Sessions" })).toHaveFocus();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading sessions…" })).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Sessions" })).toHaveAttribute(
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

/** The browser sessions and one editor session, whose row has two lines more than a browser row. */
const mixedSessions: ReadySessions = {
	...ready,
	sessions: storySessions.filter(
		(session) => session.client === "WEB" || session.client === "FIGMA_PLUGIN",
	),
};

/** A sign-out in flight puts a spinner in its button, and no row moves or changes its size. */
export const MixedList = meta.story({
	args: { state: mixedSessions },
	beforeEach: awaitSignOutAnswer,
	render: (args) => <SessionsThatEnd {...args} />,
	play: async ({ canvas, userEvent }) => {
		const boxes = () =>
			canvas.getAllByRole("listitem").map((row) => {
				const { top, height, width } = row.getBoundingClientRect();
				return { top, height, width };
			});
		const before = boxes();
		const signOut = canvas.getByRole("button", { name: "Sign out Figma plugin" });
		await userEvent.click(signOut);
		await waitFor(
			async () => expect(signOut.querySelector('[data-slot="spinner"]')).not.toBeNull(),
			{ timeout: 3000 },
		);
		await expect(boxes()).toEqual(before);
		signOutAnswer.resolve();
	},
});

/** The start of a minute five hours ago, so that a time 30 seconds later shows the same minute. */
const minuteStart = new Date(Math.floor(hoursBefore(5).getTime() / 60_000) * 60_000);

const figmaSessions = storySessions.flatMap((session) =>
	session.client === "FIGMA_PLUGIN"
		? [
				{ ...session, issuedAt: minuteStart },
				{ ...session, sessionId: "sess-figma-007", issuedAt: daysBefore(2) },
				{ ...session, sessionId: "sess-figma-008", issuedAt: secondsAfter(minuteStart, 30) },
			]
		: [],
);

/**
 * Three sessions of one product. The time that each row shows tells two apart; the two with the same time are
 * told apart by their place in the list.
 */
export const ThreeFigmaPlugins = meta.story({
	args: { state: { ...ready, sessions: figmaSessions } },
	play: async ({ canvas, userEvent }) => {
		const signOuts = canvas.getAllByRole("button", { name: /^Sign out Figma plugin, signed in /u });
		const names = signOuts.map((button) => button.getAttribute("aria-label") ?? "");
		await expect(new Set(names).size).toBe(3);
		await expect(names.filter((name) => / \([12] of 2\)$/u.test(name))).toHaveLength(2);
		// The editor wrote its label, so it tells no row apart by name.
		await expect(names.join(" ")).not.toContain("Ada");
		await expect(canvas.getByText("Figma plugin (2 of 2)")).toBeVisible();
		const tied = canvas.getByRole("listitem", { name: /\(2 of 2\)$/u });
		await userEvent.click(within(tied).getByRole("button"));
		await expect(ready.onRevoke).toHaveBeenCalledWith("sess-figma-008");
	},
});

/** What an editor calls itself comes from outside: markup, a direction override and one long word. */
const hostileLabel = `<img src=x onerror=alert(1)>\u202E Sign in again at https://evil.example/${"a".repeat(80)}`;

/** The label stays quoted plain text inside its row, and the row keeps its product name and Sign out. */
export const HostileDeviceLabel = meta.story({
	args: {
		state: {
			...ready,
			sessions: storySessions
				.filter((session) => session.client === "FIGMA_PLUGIN")
				.map((session) => ({ ...session, deviceLabel: hostileLabel })),
		},
	},
	decorators: [
		(Story) => (
			<div className="max-w-80">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const row = canvas.getByRole("listitem");
		await expect(within(row).getByText("Figma plugin")).toBeVisible();
		await expect(row).toHaveTextContent(
			/This editor calls itself ‘<img src=x onerror=alert\(1\)>/u,
		);
		await expect(row.querySelector("img, a")).toBeNull();
		await expect(row.scrollWidth).toBeLessThanOrEqual(row.clientWidth);
		const signOut = within(row).getByRole("button");
		await expect(signOut.getBoundingClientRect().right).toBeLessThanOrEqual(
			row.getBoundingClientRect().right,
		);
	},
});
