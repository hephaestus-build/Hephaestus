import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { ConnectionChannel } from "@/api/types.gen";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectDismissed, expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import {
	historyProps,
	levelPath,
	levelTool,
	OverIntegrations,
	REFUSED_BEHIND,
	statusProps,
	STOPPED_AT,
} from "@/modules/context/connections/connection-level-fixtures";
import {
	DISCONNECT_EFFECTS,
	exampleDisconnectTarget,
} from "@/modules/context/connections/disconnect-fixtures";
import { WorkspaceSlackConnection } from "./WorkspaceSlackConnection";

const slack = levelTool(
	"SLACK",
	"Acme",
	{ one: "channel", many: "channels" },
	{
		family: "CHAT",
	},
);

function channel(name: string, changes: Partial<ConnectionChannel> = {}): ConnectionChannel {
	const nativeId = `C0${name.toUpperCase().replaceAll("-", "")}`;
	return {
		nativeId,
		channelId: nativeId,
		name,
		reference: exampleReference({
			kind: "chat.channel",
			provider: "SLACK",
			id: nativeId,
			nativeLabel: `#${name}`,
		}),
		state: "reading",
		consent: "active",
		consentAnnouncedAt: daysBefore(2),
		archived: false,
		readersNotice: "posted",
		updatedAt: minutesBefore(4),
		can: ["pause", "end"],
		version: "1.1",
		...changes,
	};
}

const standup = channel("team-standup");
const design = channel("design", { state: "paused", consent: "paused", can: ["resume", "end"] });
const added = channel("support", {
	state: "waiting",
	consent: "pending",
	consentAnnouncedAt: undefined,
	readersNotice: "not_posted",
	updatedAt: undefined,
	can: ["activate", "end"],
});
const unnoticed = channel("release", {
	readersNotice: "not_posted",
	can: ["pause", "post_readers_notice", "end"],
});

type Level = ComponentProps<typeof WorkspaceSlackConnection>;

const onConnect = fn();

function channels(listed: readonly ConnectionChannel[]): NonNullable<Level["channels"]> {
	return {
		state: { status: "ready" },
		channels: listed,
		pendingId: undefined,
		onPause: fn(),
		onResume: fn(),
		ending: { status: "loading" },
		onEndingChange: fn(),
		onEnd: fn(),
		addOpen: false,
		onAddOpenChange: fn(),
		available: { status: "loading" },
		privateIds: new Set<string>(),
		onInclude: fn(async () => []),
		onActivatingChange: fn(),
		onActivate: fn(),
		reviewModel: "ready",
		history: { status: "loading" },
		onHistoryChange: fn(),
		readersNotice: {
			selection: null,
			text: { status: "loading" },
			onOpen: fn(),
			onOpenChange: fn(),
			onPost: fn(),
		},
	};
}

const connected = {
	state: "connected",
	scopeCheck: { status: "ready", accepted: true, missingScopes: [], pending: false, onRetry: fn() },
	onReconnect: fn(),
	reconnectPending: false,
	disconnectTarget: exampleDisconnectTarget("SLACK", "Slack"),
	disconnectEffects: DISCONNECT_EFFECTS.SLACK,
	onDisconnect: fn(),
	disconnectPending: false,
} satisfies Level["app"];

const SLACK_STATUS = {
	backfillSupported: false,
	rateLimit: undefined,
	webhookRegistered: undefined,
	resourceCounts: { total: 2, errored: 0, pending: 0, stale: 0 },
};
const status = { ...statusProps(slack, SLACK_STATUS), onBackfill: undefined };

/**
 * The Slack workspace of a workspace, from "not connected" to the first message that Hephaestus
 * read. The level has the places of every connection, in the same order. Slack reads nothing until
 * an admin activates a channel, and each person can keep their own messages out.
 */
const meta = preview.meta({
	component: WorkspaceSlackConnection,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: {
		level: { path: levelPath() },
		tool: slack,
		account: "Acme",
		state: { status: "ready" },
		notice: { entry: { kind: "SLACK", displayName: "Slack" } },
		status,
		app: connected,
		channels: channels([standup, design]),
		excludedSenders: {
			state: { status: "ready" },
			optOuts: [{ slackUserId: "U0974LJBPBK", name: "Grace Hopper", optedOutAt: daysBefore(12) }],
		},
		history: historyProps(),
	},
	argTypes: { cleanup: { control: false } },
	render: (args) => (
		<OverIntegrations tool={slack} level={args.level}>
			{(level) => <WorkspaceSlackConnection {...args} level={level} />}
		</OverIntegrations>
	),
});

/** The app is installed and a channel is active: Hephaestus reads it and answers there. */
export const FirstMessageArrived = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: "Acme" })).toBeVisible();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places).toEqual([
			"Channels",
			"Excluded Slack senders",
			"Slack app",
			"Sync history",
			"Disconnect Slack",
		]);
		await expect(panel.getByText("Connected")).toBeVisible();
	},
});

/** Nothing is connected. The level is one step: install the app in the Slack workspace. */
export const NotConnected = meta.story({
	args: {
		account: undefined,
		notice: undefined,
		status: undefined,
		app: { state: "disconnected", onConnect, pending: false },
		channels: undefined,
		excludedSenders: undefined,
		history: undefined,
	},
	render: (args) => (
		<OverIntegrations tool={slack} level={args.level} connected={false}>
			{(level) => <WorkspaceSlackConnection {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places).toEqual(["Connect Slack"]);
		await userEvent.click(panel.getByRole("button", { name: /^Connect Slack workspace/u }));
		await expect(onConnect).toHaveBeenCalledOnce();
	},
});

/** Right after the installation: the app works and reads nothing, because no channel is added. */
export const NoChannelYet = meta.story({
	args: {
		status: {
			...statusProps(slack, {
				...SLACK_STATUS,
				lastSuccessfulSyncAt: undefined,
				lastEventProcessedAt: undefined,
				resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
			}),
			onBackfill: undefined,
		},
		channels: channels([]),
		excludedSenders: { state: { status: "ready" }, optOuts: [] },
		history: historyProps([]),
	},
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No channels to sync yet")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Add channels" }));
		await expect(args.channels.onAddOpenChange).toHaveBeenCalledWith(true);
	},
});

/** A channel is added and not active: Hephaestus reads it only after the admin activates it. */
export const ChannelNotActivated = meta.story({
	args: { channels: channels([added, standup]) },
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Not started")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: /^Activate/u }));
		await expect(args.channels.onActivatingChange).toHaveBeenCalledOnce();
	},
});

/** A channel has no notice yet, so only the people who posted in a thread can read it. */
export const ThreadAccessNoticeNeeded = meta.story({
	args: { channels: channels([unnoticed, standup]) },
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("1 channel needs a thread access notice")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Post notice…" }));
		await expect(args.channels.readersNotice.onOpen).toHaveBeenCalledWith([unnoticed.nativeId]);
	},
});

const refused = { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: STOPPED_AT } as const;
const refusedSlack = levelTool(
	"SLACK",
	"Acme",
	{ one: "channel", many: "channels" },
	{ family: "CHAT", ...REFUSED_BEHIND, problem: refused },
);

/**
 * Slack did not confirm the token: the app stands before the channels, and Reconnect is the main
 * button. The list behind the level and the channels show the last sync from before the refusal.
 */
export const TokenNotConfirmed = meta.story({
	render: (args) => (
		<OverIntegrations tool={refusedSlack} level={args.level}>
			{(level) => <WorkspaceSlackConnection {...args} level={level} />}
		</OverIntegrations>
	),
	args: {
		channels: channels([
			{ ...standup, updatedAt: STOPPED_AT },
			{ ...design, updatedAt: STOPPED_AT },
		]),
		notice: {
			entry: { kind: "SLACK", displayName: "Slack" },
			problem: refused,
		},
		status: {
			...statusProps(slack, {
				...SLACK_STATUS,
				health: "FAILED",
				freshness: "STALE",
				lastSuccessfulSyncAt: STOPPED_AT,
				lastEventProcessedAt: STOPPED_AT,
			}),
			onBackfill: undefined,
			nextAction: "NONE",
		},
		app: {
			...connected,
			problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT" },
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Token not confirmed")).toBeVisible();
		await expect(panel.queryByText(/minutes ago/u)).not.toBeInTheDocument();
		const places = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(places.slice(0, 2)).toEqual(["Slack app", "Channels"]);
		await expect(places.at(-1)).toBe("Disconnect Slack");
	},
});

/** The instance lost its Slack app: nothing syncs, and the only step here is the way out. */
export const AppUnavailable = meta.story({
	args: {
		notice: {
			entry: { kind: "SLACK", displayName: "Slack", noActionReason: "APP_UNAVAILABLE" },
		},
		status: undefined,
		app: { ...connected, appUnavailable: true },
		channels: undefined,
		excludedSenders: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("The Slack app is unavailable")).toBeVisible();
		await expect(panel.queryByRole("button", { name: "Reconnect Slack" })).toBeNull();
		await expect(panel.getByRole("button", { name: "Disconnect Slack…" })).toBeEnabled();
	},
});

/** The way out asks first, and says what goes and what stays. */
export const Disconnect = meta.story({
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Disconnect Slack…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Slack?" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("Questions asked in Slack and their answers"),
		).toBeVisible();
		await expect(connected.onDisconnect).not.toHaveBeenCalled();
	},
});

/** The route's part: the disconnect runs, then the level reads Slack as not connected. */
function DisconnectThatEnds(args: Level) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	if (state === "disconnected") {
		return (
			<WorkspaceSlackConnection
				level={args.level}
				tool={args.tool}
				state={{ status: "ready" }}
				app={{ state: "disconnected", onConnect: fn(), pending: false }}
			/>
		);
	}
	return (
		<WorkspaceSlackConnection
			{...args}
			app={{
				...connected,
				disconnectPending: state === "disconnecting",
				onDisconnect: (target) => {
					connected.onDisconnect(target);
					setState("disconnecting");
					void standInRequest().then(() => setState("disconnected"));
				},
			}}
		/>
	);
}

/**
 * Disconnecting from the keyboard. A confirm closes the dialog, and the button keeps the focus while
 * the disconnect runs. Then the sections of the connection leave, and the focus goes to the heading
 * over "Connect Slack workspace", not to the page.
 */
export const DisconnectByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<OverIntegrations tool={slack} level={args.level}>
			{(level) => <DisconnectThatEnds {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const drawer = await settledDrawerPanel();
		const panel = within(drawer);
		const trigger = panel.getByRole("button", { name: "Disconnect Slack…" });
		const dialog = await openConfirmByKeyboard(trigger, "Disconnect Slack?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect Slack" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(connected.onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(drawer, "Disconnecting…");
		await waitFor(async () =>
			expect(panel.getByRole("heading", { name: "Connect Slack" })).toHaveFocus(),
		);
		await expect(panel.getByRole("button", { name: /^Connect Slack workspace/u })).toBeVisible();
	},
});

/** The connection is on its way: the level keeps its places and claims nothing. */
export const Loading = meta.story({
	args: {
		account: undefined,
		state: { status: "loading" },
		notice: undefined,
		status: undefined,
		app: undefined,
		channels: undefined,
		excludedSenders: undefined,
		history: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { level: 3 })).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		...Loading.input.args,
		state: {
			status: "error",
			pending: false,
			onRetry: fn(),
			error: new Error("503 Service Unavailable"),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Couldn’t load the Slack connection")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

/** A refresh failed: the level keeps the last answer and everything an admin was doing in it. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			status: "ready",
			refreshFailure: {
				pending: false,
				onRetry: fn(),
				error: new Error("503 Service Unavailable"),
			},
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Couldn’t refresh the Slack connection")).toBeVisible();
		await expect(panel.getByRole("heading", { name: "Channels" })).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Channels" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Channels" })).toBeVisible();
	},
});
