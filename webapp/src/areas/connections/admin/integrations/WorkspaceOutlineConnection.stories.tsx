import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { ConnectionCollection } from "@/api/types.gen";
import {
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysAfter, daysBefore, minutesBefore } from "@/stories/story-clock";

import {
	historyProps,
	levelPath,
	levelReviews,
	levelTool,
	OverIntegrations,
	REFUSED_BEHIND,
	statusProps,
	STOPPED_AT,
	stoppedSync,
} from "./connection-level-fixtures";
import { DISCONNECT_EFFECTS, exampleDisconnectTarget } from "./disconnect-fixtures";
import { WorkspaceOutlineConnection } from "./WorkspaceOutlineConnection";

const COLLECTION = { one: "collection", many: "collections" };
const ACCOUNT = "wiki.acme.dev";

const outline = levelTool("OUTLINE", ACCOUNT, COLLECTION, { family: "DOCUMENTATION" });

function collection(
	name: string,
	changes: Partial<ConnectionCollection> = {},
): ConnectionCollection {
	const nativeId = `col-${name.toLowerCase().replaceAll(" ", "-")}`;
	return {
		nativeId,
		collectionId: nativeId,
		name,
		state: "reading",
		updatedAt: minutesBefore(4),
		can: ["pause", "end"],
		version: "1.1",
		...changes,
	};
}

const engineering = collection("Engineering");
const handbook = collection("Handbook");
const research = collection("Research notes", {
	state: "paused",
	updatedAt: daysBefore(3),
	can: ["resume", "end"],
});

type Level = ComponentProps<typeof WorkspaceOutlineConnection>;

function collections(listed: readonly ConnectionCollection[]): NonNullable<Level["collections"]> {
	return {
		state: { status: "ready" },
		collections: listed,
		pendingId: undefined,
		onPause: fn(),
		onResume: fn(),
		ending: { status: "loading" },
		onEndingChange: fn(),
		onEnd: fn(),
		addOpen: false,
		onAddOpenChange: fn(),
		available: { status: "loading" },
		onInclude: fn(async () => []),
	};
}

const onConnect = fn();

/** Before the workspace stores a connection: the server offers the step that connects. */
const notConnected = {
	nextAction: "CONNECT",
	onConnect,
	onReplaceToken: fn(async () => true),
} satisfies Level["access"];

/** A stored key that Outline accepts and lets Hephaestus read about. */
const connected = {
	connection: { state: "ACTIVE" },
	nextAction: "SYNC",
	apiKeyStatus: {
		accepted: true,
		name: "Hephaestus",
		last4: "9f2c",
		lastActiveAt: minutesBefore(4),
		expiresAt: daysAfter(120),
	},
	tokenState: { status: "ready" },
	checkConnection: { pending: false, onCheck: fn() },
	onConnect,
	onReplaceToken: fn(async () => true),
} satisfies Level["access"];

// Outline names no rate limit, and Hephaestus reads a collection whole, so it imports no older work.
const OUTLINE_STATUS = {
	backfillSupported: false,
	rateLimit: undefined,
	resourceCounts: { total: 3, errored: 0, pending: 0, stale: 0 },
};
const status = { ...statusProps(outline, OUTLINE_STATUS), onBackfill: undefined };

const LATEST_DOCUMENT = {
	title: "How we review a pull request",
	url: "https://wiki.acme.dev/doc/how-we-review-a-pull-request-Yq3",
	seenAt: minutesBefore(4),
	status: "COMPLETE",
};
const reviews = levelReviews("Outline", {
	latest: { status: "ready", change: LATEST_DOCUMENT },
});

const disconnect = {
	target: exampleDisconnectTarget("OUTLINE", "Outline"),
	disconnectEffects: DISCONNECT_EFFECTS.OUTLINE,
	onDisconnect: fn(),
	pending: false,
} satisfies Level["disconnect"];

/**
 * The Outline of a workspace, from "not connected" to the first document that Hephaestus read. The
 * level has the places of every connection, in the same order. Outline is the one tool that an admin
 * connects with a pasted API key, and it reads only the collections that the admin adds.
 */
const meta = preview.meta({
	component: WorkspaceOutlineConnection,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: {
		level: { path: levelPath() },
		tool: outline,
		account: ACCOUNT,
		state: { status: "ready" },
		notice: { entry: { kind: "OUTLINE", displayName: "Outline" } },
		status,
		access: connected,
		collections: collections([engineering, handbook, research]),
		reviews,
		history: historyProps(),
		disconnect,
	},
	argTypes: {
		confirmation: { control: false },
		reviews: { control: false },
		cleanup: { control: false },
	},
	render: (args) => (
		<OverIntegrations tool={outline} level={args.level}>
			{(level) => <WorkspaceOutlineConnection {...args} level={level} />}
		</OverIntegrations>
	),
});

/** The list behind the level says the same as the level. */
function behind(changes: Parameters<typeof levelTool>[3]) {
	const tool = levelTool("OUTLINE", ACCOUNT, COLLECTION, { family: "DOCUMENTATION", ...changes });
	return function LevelOverList(args: Level) {
		return (
			<OverIntegrations tool={tool} level={args.level}>
				{(level) => <WorkspaceOutlineConnection {...args} level={level} />}
			</OverIntegrations>
		);
	};
}

function placesOf(panel: Pick<typeof screen, "getAllByRole">) {
	return panel.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent);
}

/** The key works and a collection is added: Hephaestus reads its documents and comments on them. */
export const FirstDocumentArrived = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: ACCOUNT })).toBeVisible();
		await expect(placesOf(panel)).toEqual([
			"Collections",
			"Reviews",
			"API key",
			"Sync history",
			"Disconnect Outline",
		]);
		await expect(panel.getByText("Outline accepts this key")).toBeVisible();
		await expect(panel.getByRole("link", { name: /How we review a pull request/u })).toBeVisible();
	},
});

/** Nothing is connected. The level is one step: the address of the server and an API key. */
export const NotConnected = meta.story({
	args: {
		account: undefined,
		notice: undefined,
		status: undefined,
		access: notConnected,
		collections: undefined,
		reviews: undefined,
		history: undefined,
		disconnect: undefined,
	},
	render: (args) => (
		<OverIntegrations tool={outline} level={args.level} connected={false}>
			{(level) => <WorkspaceOutlineConnection {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(placesOf(panel)).toEqual(["Connect Outline"]);
		const submit = panel.getByRole("button", { name: "Connect Outline" });
		await expect(submit).toBeDisabled();
		await userEvent.type(panel.getByLabelText("Server URL"), "https://wiki.acme.dev");
		await userEvent.type(panel.getByLabelText("API key"), "ol_api_example");
		await userEvent.click(submit);
		await expect(onConnect).toHaveBeenCalledWith({
			serverUrl: "https://wiki.acme.dev",
			apiKey: "ol_api_example",
		});
	},
});

/** Right after the connect: the key works and Hephaestus reads nothing, because no collection is added. */
export const NoCollectionYet = meta.story({
	args: {
		status: {
			...statusProps(outline, {
				...OUTLINE_STATUS,
				lastSuccessfulSyncAt: undefined,
				lastEventProcessedAt: undefined,
				resourceCounts: { total: 0, errored: 0, pending: 0, stale: 0 },
			}),
			onBackfill: undefined,
		},
		access: {
			...connected,
			apiKeyStatus: { ...connected.apiKeyStatus, lastActiveAt: minutesBefore(1) },
		},
		collections: collections([]),
		reviews: levelReviews("Outline", {
			reading: "empty",
			permission: { status: "ready", reviewsEnabled: true, enabled: false },
			latest: { status: "ready" },
		}),
		history: historyProps([]),
	},
	render: behind({
		createdAt: minutesBefore(1),
		updatedAt: minutesBefore(1),
		progress: { included: { total: 0, errored: 0, pending: 0, stale: 0 } },
	}),
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No collections to sync yet")).toBeVisible();
		await expect(panel.getByText("Choose collections to review.")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Add collections" }));
		await expect(args.collections.onAddOpenChange).toHaveBeenCalledWith(true);
	},
});

/** Outline refuses the stored key: the key stands before the collections, and nothing says that it syncs. */
export const KeyRefused = meta.story({
	args: {
		notice: {
			entry: { kind: "OUTLINE", displayName: "Outline", noActionReason: "PROBLEM" },
			problem: REFUSED_BEHIND.problem,
		},
		syncStopped: true,
		status: {
			...statusProps(outline, {
				...OUTLINE_STATUS,
				health: "FAILED",
				freshness: "STALE",
				lastSuccessfulSyncAt: STOPPED_AT,
				lastEventProcessedAt: STOPPED_AT,
			}),
			onBackfill: undefined,
			nextAction: "NONE",
		},
		// The notice says that Outline refuses the key, so the section repeats no answer about it.
		access: {
			...connected,
			nextAction: "NONE",
			noActionReason: "PROBLEM",
			apiKeyStatus: undefined,
		},
		collections: collections([
			{ ...engineering, updatedAt: STOPPED_AT },
			{ ...handbook, updatedAt: STOPPED_AT },
			research,
		]),
		reviews: levelReviews("Outline", {
			reading: "stopped",
			latest: { status: "ready", change: { ...LATEST_DOCUMENT, seenAt: STOPPED_AT } },
		}),
		history: stoppedSync(outline, "Outline").history,
	},
	render: behind(REFUSED_BEHIND),
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(placesOf(panel).slice(0, 3)).toEqual(["API key", "Collections", "Reviews"]);
		await expect(panel.queryByText("Active")).toBeNull();
		await expect(panel.queryByText(/Next sync/u)).toBeNull();
		await expect(panel.getByText("Reviews wait until the connection syncs again.")).toBeVisible();
		// The key waits for the admin, so its form stands open and nothing closes it.
		await expect(panel.queryByRole("button", { name: "Cancel" })).toBeNull();
		await userEvent.type(panel.getByLabelText("New API key"), "ol_api_new{Enter}");
		await expect(args.access.onReplaceToken).toHaveBeenCalledWith("ol_api_new");
	},
});

/** Outline did not answer the check: the key is not known to work, so it stands first with a retry. */
export const KeyCheckFailed = meta.story({
	args: {
		access: {
			...connected,
			apiKeyStatus: undefined,
			checkConnection: undefined,
			tokenState: {
				status: "error",
				pending: false,
				onRetry: fn(),
				error: new Error("502 Bad Gateway"),
			},
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(placesOf(panel).slice(0, 2)).toEqual(["API key", "Collections"]);
		await expect(panel.getByText("Couldn’t check the Outline API key")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(panel.queryByRole("button", { name: "Check connection" })).toBeNull();
	},
});

/** The instance lost its Outline app: nothing syncs, and the only step here is the way out. */
export const AppUnavailable = meta.story({
	args: {
		notice: {
			entry: { kind: "OUTLINE", displayName: "Outline", noActionReason: "APP_UNAVAILABLE" },
		},
		status: undefined,
		access: {
			...connected,
			nextAction: "NONE",
			noActionReason: "APP_UNAVAILABLE",
			apiKeyStatus: undefined,
			tokenState: undefined,
		},
		collections: undefined,
		reviews: undefined,
	},
	render: behind({ nextAction: "NONE", noActionReason: "APP_UNAVAILABLE" }),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("The Outline app is unavailable")).toBeVisible();
		await expect(placesOf(panel)).toEqual(["Sync history", "Disconnect Outline"]);
		await expect(panel.getByRole("button", { name: "Disconnect Outline…" })).toBeEnabled();
	},
});

/** The way out asks first, and says what goes and what stays. */
export const Disconnect = meta.story({
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Disconnect Outline…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Outline?" });
		await expectSettledVisible(dialog);
		await expect(disconnect.onDisconnect).not.toHaveBeenCalled();
	},
});

/** The route's part: the disconnect runs, then the level reads Outline as not connected. */
function DisconnectThatEnds(args: Level) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	if (state === "disconnected") {
		return (
			<WorkspaceOutlineConnection
				level={args.level}
				tool={args.tool}
				state={{ status: "ready" }}
				access={notConnected}
			/>
		);
	}
	return (
		<WorkspaceOutlineConnection
			{...args}
			access={{ ...connected, disconnectPending: state === "disconnecting" }}
			disconnect={{
				...disconnect,
				pending: state === "disconnecting",
				onDisconnect: (target) => {
					disconnect.onDisconnect(target);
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
 * over the form that connects again, not to the page.
 */
export const DisconnectByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<OverIntegrations tool={outline} level={args.level}>
			{(level) => <DisconnectThatEnds {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const drawer = await settledDrawerPanel();
		const panel = within(drawer);
		const trigger = panel.getByRole("button", { name: "Disconnect Outline…" });
		const dialog = await openConfirmByKeyboard(trigger, "Disconnect Outline?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect Outline" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(disconnect.onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(drawer, "Disconnecting…");
		await waitFor(async () =>
			expect(panel.getByRole("heading", { name: "Connect Outline" })).toHaveFocus(),
		);
		await expect(panel.getByLabelText("Server URL")).toHaveValue("");
	},
});

/** The connection is on its way: the level keeps its places and claims nothing. */
export const Loading = meta.story({
	args: {
		account: undefined,
		state: { status: "loading" },
		notice: undefined,
		status: undefined,
		access: undefined,
		collections: undefined,
		reviews: undefined,
		history: undefined,
		disconnect: undefined,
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
		await expect(panel.getByText("Couldn’t load the Outline connection")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

/** Long names wrap inside the level, and the buttons of a collection stay in reach. */
export const LongNames = meta.story({
	args: {
		account: "documentation.engineering.internal.acme-corporation.example",
		collections: collections([
			collection(
				"Engineering handbook, architecture decisions and the runbooks of the platform team",
			),
			handbook,
		]),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByRole("heading", { level: 2, name: /^documentation\.engineering/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Collections" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Collections" })).toBeVisible();
	},
});
