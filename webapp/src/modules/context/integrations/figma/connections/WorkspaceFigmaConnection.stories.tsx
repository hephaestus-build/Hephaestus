import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { FigmaSelection } from "@/api/types.gen";
import { setupForName } from "@/domain/integrations/setup";
import {
	endStandInRequests,
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed, expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, minutesBefore } from "@/stories/story-clock";
import type { SelectionCheck } from "./FileSelection";

import {
	levelPath,
	levelReviews,
	levelTool,
	OverIntegrations,
} from "@/modules/context/connections/connection-level-fixtures";
import {
	DISCONNECT_EFFECTS,
	exampleDisconnectTarget,
} from "@/modules/context/connections/disconnect-fixtures";
import { WorkspaceFigmaConnection } from "./WorkspaceFigmaConnection";

const setup = setupForName("Figma");

const ACCOUNT = "Acme Design";
const FILE_KEY = "Qm3xLp0aVtR8sKd2WzYb1N";
const NEW_KEY = "Hk7cTn4eJw2uPq9sLm5xAd";

// The server stores no sync progress for Figma, so the list behind the level names no last sync.
const SETUP = { family: "DESIGN", nextAction: "NONE", progress: undefined } as const;
const figma = levelTool("FIGMA", ACCOUNT, setup.scope, SETUP);

const paymentFile = {
	id: "6c1f2a9e-0d5b-4f0e-9a57-2f6f6f1c8a11",
	name: "Payment",
	scope: `file:${FILE_KEY}`,
	workspaceVisible: true,
} satisfies FigmaSelection;
const researchFolder = {
	id: "b0a1c7d2-3e4f-4a5b-8c6d-7e8f9a0b1c2d",
	name: "Research",
	scope: "folder:104829371",
	workspaceVisible: false,
} satisfies FigmaSelection;

type Level = ComponentProps<typeof WorkspaceFigmaConnection>;

function files(selections: readonly FigmaSelection[]): NonNullable<Level["files"]> {
	return {
		state: { status: "ready" },
		selections,
		onEndingChange: fn(),
		onEnd: fn(),
		includeOpen: false,
		onIncludeOpenChange: fn(),
		check: { status: "idle" },
		onCheck: fn(),
		onChange: fn(),
		onInclude: fn(),
	};
}

const onConnect = fn();
const onReconnect = fn();

const notConnected = { state: "disconnected", onConnect, pending: false } satisfies Level["access"];
const connected = {
	state: "connected",
	onReconnect,
	reconnectPending: false,
	disconnectPending: false,
} satisfies Level["access"];

const LATEST_DESIGN = {
	title: "Payment",
	url: `https://www.figma.com/file/${FILE_KEY}`,
	seenAt: minutesBefore(4),
	status: "COMPLETE",
};
const reviews = levelReviews("Figma", { latest: { status: "ready", change: LATEST_DESIGN } });

const disconnect = {
	target: exampleDisconnectTarget("FIGMA", "Figma"),
	disconnectEffects: DISCONNECT_EFFECTS.FIGMA,
	onDisconnect: fn(),
	pending: false,
} satisfies Level["disconnect"];

/**
 * The Figma of a workspace, from "not connected" to the first file that Hephaestus reads. The level
 * has the places of every connection, in the same order. Figma is the one tool whose admin pastes a
 * link for each file or folder, and decides for each who in the workspace can see it.
 */
const meta = preview.meta({
	component: WorkspaceFigmaConnection,
	tags: ["drawer-level"],
	parameters: {
		docs: isolatedDocs,
		layout: "fullscreen",
		router: { initialUrl: "/w/acme/admin/integrations" },
	},
	args: {
		level: { path: levelPath() },
		tool: figma,
		account: ACCOUNT,
		state: { status: "ready" },
		notice: { entry: { kind: "FIGMA", displayName: "Figma" } },
		access: connected,
		files: files([paymentFile, researchFolder]),
		reviews,
		disconnect,
	},
	argTypes: {
		reviews: { control: false },
		cleanup: { control: false },
	},
	render: (args) => (
		<OverIntegrations tool={figma} level={args.level}>
			{(level) => <WorkspaceFigmaConnection {...args} level={level} />}
		</OverIntegrations>
	),
});

/** The list behind the level says the same as the level. */
function behind(changes: Parameters<typeof levelTool>[3]) {
	const tool = levelTool("FIGMA", ACCOUNT, setup.scope, { ...SETUP, ...changes });
	return function LevelOverList(args: Level) {
		return (
			<OverIntegrations tool={tool} level={args.level}>
				{(level) => <WorkspaceFigmaConnection {...args} level={level} />}
			</OverIntegrations>
		);
	};
}

function placesOf(panel: Pick<typeof screen, "getAllByRole">) {
	return panel.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent);
}

/** The account is connected and a file is included: Hephaestus reads it and comments in it. */
export const FirstFileIncluded = meta.story({
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: ACCOUNT })).toBeVisible();
		await expect(placesOf(panel)).toEqual([
			"Files",
			"Reviews",
			"Figma account",
			"Disconnect Figma",
		]);
		// The server stores no name for a selection. A file opens in Figma, which shows it.
		await expect(panel.getByRole("link", { name: `File ${FILE_KEY}` })).toHaveAttribute(
			"href",
			`https://www.figma.com/file/${FILE_KEY}`,
		);
		await expect(panel.getByRole("button", { name: "Remove… Folder 104829371" })).toBeVisible();
		await expect(panel.getByText("Only members with confirmed Figma access")).toBeVisible();
		await expect(panel.getByText("Hephaestus can read these files.")).toBeVisible();
	},
});

/** Nothing is connected. The level is one step: the sign-in at Figma. */
export const NotConnected = meta.story({
	args: {
		account: undefined,
		notice: undefined,
		access: notConnected,
		files: undefined,
		reviews: undefined,
		disconnect: undefined,
	},
	render: (args) => (
		<OverIntegrations tool={figma} level={args.level} connected={false}>
			{(level) => <WorkspaceFigmaConnection {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(placesOf(panel)).toEqual(["Connect Figma"]);
		await userEvent.click(panel.getByRole("button", { name: "Connect Figma" }));
		await expect(onConnect).toHaveBeenCalledOnce();
	},
});

/** Right after the sign-in: the account is connected and Hephaestus reads nothing yet. */
export const NoFileYet = meta.story({
	args: {
		files: files([]),
		reviews: levelReviews("Figma", {
			reading: "empty",
			latest: { status: "ready" },
		}),
	},
	render: behind({ createdAt: minutesBefore(1), updatedAt: minutesBefore(1) }),
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No files yet")).toBeVisible();
		await expect(panel.getByText("Choose files to review.")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Include files" }));
		await expect(args.files.onIncludeOpenChange).toHaveBeenCalledWith(true);
	},
});

/** The route's part: Figma answers the check, the server stores the choice, and the list gets it. */
function IncludeThatStores(args: Level) {
	const [open, setOpen] = useState(false);
	const [check, setCheck] = useState<SelectionCheck>({ status: "idle" });
	const [selections, setSelections] = useState<readonly FigmaSelection[]>([]);
	return (
		<WorkspaceFigmaConnection
			{...args}
			files={{
				...files(selections),
				includeOpen: open,
				onIncludeOpenChange: (next) => {
					setCheck({ status: "idle" });
					setOpen(next);
				},
				check,
				onChange: () => setCheck({ status: "idle" }),
				onCheck: (scope) => setCheck({ status: "checked", scope, name: "Payment", files: 1 }),
				onInclude: (scope, workspaceVisible) => {
					setCheck((current) =>
						current.status === "checked" ? { ...current, pending: true } : current,
					);
					void standInRequest().then(() => {
						setSelections([{ id: "7d2c", name: "Payment", scope, workspaceVisible }]);
						setOpen(false);
					});
				},
			}}
			reviews={levelReviews("Figma", {
				reading: selections.length === 0 ? "empty" : "ready",
				latest: { status: "ready" },
			})}
		/>
	);
}

/**
 * The first file, from the keyboard and the pointer. The check shows what the account can open and
 * adds nothing. The choice of who can see the file comes before the file is included. Then the dialog
 * closes, the file is in the list, and the focus is back on the button that opened the dialog.
 */
export const IncludeFile = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<OverIntegrations tool={figma} level={args.level}>
			{(level) => <IncludeThatStores {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const open = panel.getByRole("button", { name: "Include files" });
		await userEvent.click(open);
		const dialog = await screen.findByRole("dialog", { name: "Include files" });
		await expectSettledVisible(dialog);
		await userEvent.type(
			within(dialog).getByLabelText("Figma link or folder ID"),
			`https://www.figma.com/design/${NEW_KEY}/Payment?node-id=6-7`,
		);
		await userEvent.click(within(dialog).getByRole("button", { name: "Check files" }));
		await expect(within(dialog).getByText("Payment · 1 file")).toBeVisible();
		await expect(within(dialog).getByRole("radio", { name: /Everyone/u })).toBeChecked();
		await userEvent.click(within(dialog).getByRole("button", { name: "Include file" }));
		// The dialog stays while the server stores the choice, and nothing closes it.
		await userEvent.keyboard("{Escape}");
		await expect(within(dialog).getByLabelText("Figma link or folder ID")).toBeDisabled();
		endStandInRequests();
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Include files" })).toBeNull(),
		);
		await expect(await panel.findByRole("link", { name: `File ${NEW_KEY}` })).toBeVisible();
		await expect(panel.getByText("Hephaestus can read these files.")).toBeVisible();
		await waitFor(async () => expect(open).toHaveFocus());
	},
});

/** The dialog as the admin first sees it: one field, and what a link or a folder ID includes. */
export const IncludeOpen = meta.story({
	args: { files: { ...files([paymentFile]), includeOpen: true } },
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Include files" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("Include a Figma file, a FigJam board or a folder."),
		).toBeVisible();
		await expect(within(dialog).getByRole("button", { name: "Check files" })).toBeVisible();
	},
});

/** Removing a selection asks first, and says that the originals stay in Figma. */
export const RemoveSelection = meta.story({
	args: { files: { ...files([paymentFile, researchFolder]), endingId: researchFolder.id } },
	play: async () => {
		const dialog = await screen.findByRole("alertdialog", { name: "Remove Folder 104829371?" });
		await expectSettledVisible(dialog);
		await expect(
			within(dialog).getByText("The originals and comments stay in Figma."),
		).toBeVisible();
	},
});

const REFUSED = {
	nextAction: "NONE",
	noActionReason: "PROBLEM",
	problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: daysBefore(2) },
} as const;

/** Figma refuses the stored access: the account stands before the files, and the reconnect is the main step. */
export const AccessRefused = meta.story({
	args: {
		notice: {
			entry: { kind: "FIGMA", displayName: "Figma", noActionReason: "PROBLEM" },
			problem: REFUSED.problem,
		},
		reviews: levelReviews("Figma", {
			reading: "stopped",
			latest: { status: "ready", change: { ...LATEST_DESIGN, seenAt: daysBefore(2) } },
		}),
	},
	render: behind(REFUSED),
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(placesOf(panel).slice(0, 3)).toEqual(["Figma account", "Files", "Reviews"]);
		await expect(panel.getByText("Figma no longer accepts this token")).toBeVisible();
		await expect(panel.getByText("Reviews wait until the connection syncs again.")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Reconnect Figma" }));
		await expect(onReconnect).toHaveBeenCalledOnce();
	},
});

/** The organization lost its Figma app: nothing is read, and the only step here is the way out. */
export const AppUnavailable = meta.story({
	args: {
		notice: {
			entry: { kind: "FIGMA", displayName: "Figma", noActionReason: "APP_UNAVAILABLE" },
		},
		access: undefined,
		files: undefined,
		reviews: undefined,
	},
	render: behind({ noActionReason: "APP_UNAVAILABLE" }),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("The Figma app is unavailable")).toBeVisible();
		await expect(placesOf(panel)).toEqual(["Disconnect Figma"]);
		await expect(panel.getByRole("button", { name: "Disconnect Figma…" })).toBeEnabled();
	},
});

/** This instance has turned Figma off: the server refuses every step, so the level offers none. */
export const NotEnabled = meta.story({
	args: {
		notice: undefined,
		access: { state: "not-enabled" },
		files: undefined,
		reviews: undefined,
		disconnect: undefined,
	},
	render: behind({ noActionReason: "NOT_ENABLED" }),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(placesOf(panel)).toEqual(["Figma account"]);
		await expect(panel.getByText("Figma is not enabled on this instance")).toBeVisible();
		await expect(panel.queryByRole("button", { name: /Figma/u })).toBeNull();
	},
});

/** The connection ended and its data is not erased yet: nothing can connect until it is. */
export const Erasing = meta.story({
	args: {
		notice: undefined,
		access: { state: "erasing" },
		files: undefined,
		reviews: undefined,
		disconnect: undefined,
	},
	render: behind({ state: "DISCONNECTED", noActionReason: "ERASING" }),
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Hephaestus is still erasing the data")).toBeVisible();
		await expect(panel.queryByRole("button", { name: /Connect Figma/u })).toBeNull();
	},
});

/** The way out asks first, and says what goes and what stays. */
export const Disconnect = meta.story({
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Disconnect Figma…" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Disconnect Figma?" });
		await expectSettledVisible(dialog);
		await expect(disconnect.onDisconnect).not.toHaveBeenCalled();
	},
});

/** The route's part: the disconnect runs, then the level reads Figma as not connected. */
function DisconnectThatEnds(args: Level) {
	const [state, setState] = useState<"connected" | "disconnecting" | "disconnected">("connected");
	if (state === "disconnected") {
		return (
			<WorkspaceFigmaConnection
				level={args.level}
				tool={args.tool}
				state={{ status: "ready" }}
				access={notConnected}
			/>
		);
	}
	return (
		<WorkspaceFigmaConnection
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
 * over the step that connects again, not to the page.
 */
export const DisconnectByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<OverIntegrations tool={figma} level={args.level}>
			{(level) => <DisconnectThatEnds {...args} level={level} />}
		</OverIntegrations>
	),
	play: async ({ userEvent }) => {
		const drawer = await settledDrawerPanel();
		const panel = within(drawer);
		const trigger = panel.getByRole("button", { name: "Disconnect Figma…" });
		const dialog = await openConfirmByKeyboard(trigger, "Disconnect Figma?");
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Disconnect Figma" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(disconnect.onDisconnect).toHaveBeenCalledOnce();
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expectPendingKeepsFocus(drawer, "Disconnecting…");
		await waitFor(async () =>
			expect(panel.getByRole("heading", { name: "Connect Figma" })).toHaveFocus(),
		);
	},
});

/** The connection is on its way: the level claims nothing. */
export const Loading = meta.story({
	args: {
		account: undefined,
		state: { status: "loading" },
		notice: undefined,
		access: undefined,
		files: undefined,
		reviews: undefined,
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
		await expect(panel.getByText("Couldn’t load the Figma connection")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

/** The list of files did not load: the level keeps its places, and Reviews claim no reader. */
export const FilesNotLoaded = meta.story({
	args: {
		files: {
			...files([]),
			state: {
				status: "error",
				pending: false,
				onRetry: fn(),
				error: new Error("503 Service Unavailable"),
			},
		},
		reviews: levelReviews("Figma", { reading: "unavailable", latest: { status: "ready" } }),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Couldn’t load the files")).toBeVisible();
		await expect(panel.getByText("We could not confirm what Hephaestus can read.")).toBeVisible();
	},
});

/** A long account name and the longest file key wrap inside the level. */
export const LongNames = meta.story({
	args: {
		account: "Acme Corporation Design Systems and Brand Experience Platform Team",
		files: files([
			{ ...paymentFile, scope: `file:${"Qm3xLp0aVtR8sKd2WzYb1N".repeat(5)}` },
			researchFolder,
		]),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByRole("heading", { level: 2, name: /^Acme Corporation Design/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const OnAPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Files" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "Files" })).toBeVisible();
	},
});
