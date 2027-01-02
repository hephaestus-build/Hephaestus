import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import {
	CredentialChallenge,
	expectCredentialChallenge,
} from "@/app/credential-confirmation-example";
import { exampleReference } from "@/stories/integrations/test-data";

import { daysAfter, daysBefore } from "@/stories/story-clock";

import { OUTLINE_HEADING_ID, WorkspaceOutlineAccess } from "./WorkspaceOutlineAccess";

/**
 * The access of Outline, the one tool that an admin connects with a pasted API key. Without a
 * connection it is the form that connects (server URL and API key). With one, it shows whether
 * Outline accepts the stored key, checks it and replaces it. The status, the collections and the way
 * out are other sections of the level: `WorkspaceOutlineConnection` shows them together.
 */
const meta = preview.meta({
	component: WorkspaceOutlineAccess,
	parameters: { layout: "padded" },
	args: {
		connection: undefined,
		nextAction: "CONNECT",
		onConnect: fn(),
		checkConnection: { pending: false, onCheck: fn() },
		onReplaceToken: fn(async () => true),
	},
});

const connection = {
	state: "ACTIVE",
	displayName: "Acme Wiki",
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "tool",
		id: "7",
		title: "Outline",
		host: "wiki.example.org:8443",
	}),
} as const;

/** A key Outline accepts, whose key metadata it also lets us read. */
const healthyToken = {
	accepted: true,
	name: "Hephaestus mirror",
	last4: "9f2c",
	lastActiveAt: daysBefore(1),
	expiresAt: daysAfter(120),
};

/** Cold start — no prefilled server URL (a prefill would ship a self-host key to Outline Cloud). */
export const Disconnected = meta.story({
	args: { connection: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText(/server url/iu)).toHaveValue("");
		await expect(canvas.getByRole("button", { name: /connect outline/iu })).toBeDisabled();
	},
});

export const KeyPermissions = meta.story({
	play: async ({ canvas }) => {
		const guide = canvas.getByRole("button", { name: /which permissions/iu });
		await userEvent.click(guide);
		await expect(guide).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.getByText(/manage webhook subscriptions/iu)).toBeVisible();
		await expect(canvas.getByText(/turn on reviews after you connect/iu)).toBeVisible();
	},
});

export const AfterSignIn = meta.story({
	args: { initialServerUrl: "https://wiki.acme.dev" },
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText(/server url/iu)).toHaveValue("https://wiki.acme.dev");
		await expect(canvas.getByLabelText("API key")).toHaveValue("");
		await expect(canvas.getByText(/links their Outline account with OAuth/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /which permissions/iu }));
		await expect(
			canvas.getByText(/document users, collection members and group members/u),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: /connect outline/iu })).toBeDisabled();
	},
});

/** Both fields have to be filled — the key alone leaves connect disabled. Enter then connects. */
export const DisconnectedReadyToConnect = meta.story({
	args: { connection: undefined },
	play: async ({ args, canvas }) => {
		await userEvent.type(canvas.getByLabelText("API key"), "ol_api_secret{Enter}");
		await expect(canvas.getByRole("button", { name: /connect outline/iu })).toBeDisabled();
		await expect(args.onConnect).not.toHaveBeenCalled();

		await userEvent.click(canvas.getByLabelText(/server url/iu));
		await userEvent.paste("https://wiki.acme.dev");
		await expect(canvas.getByRole("button", { name: /connect outline/iu })).toBeEnabled();
		await userEvent.keyboard("{Enter}");
		await expect(args.onConnect).toHaveBeenCalledWith({
			serverUrl: "https://wiki.acme.dev",
			apiKey: "ol_api_secret",
		});
	},
});

/** Edge: a non-https server URL surfaces the format error and keeps connect disabled. */
export const InvalidServerUrl = meta.story({
	args: { connection: undefined },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByLabelText(/server url/iu));
		await userEvent.paste("ftp://internal");
		await expect(canvas.getByText(/enter an https:\/\/ url/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: /connect outline/iu })).toBeDisabled();
	},
});

/** Connect failed — the ProblemDetail message is anchored inline under the form. */
export const ConnectError = meta.story({
	args: {
		connection: undefined,
		errorMessage: "The Outline API rejected the key (401).",
	},
	play: async ({ canvas }) => {
		const alert = canvas.getByRole("alert");
		await expect(alert).toHaveTextContent("Couldn’t connect Outline");
		await expect(alert).toHaveTextContent(/rejected the key/iu);
	},
});

/**
 * This instance has not enabled Outline: the section offers no connect form, so no request can fail, and
 * it names the guide an operator follows to enable it.
 */
export const NotEnabled = meta.story({
	args: { connection: undefined, nextAction: "NONE", noActionReason: "NOT_ENABLED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline is not enabled on this instance")).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "Server URL" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: "Connect Outline" })).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("link", { name: "enables the Outline integration (opens in a new tab)" }),
		).toHaveAttribute("href", expect.stringMatching(/\/admin\/connect-outline$/u));
	},
});

export const ConnectedButNotEnabled = meta.story({
	args: {
		connection,
		nextAction: "NONE",
		noActionReason: "NOT_ENABLED",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Outline is not enabled on this instance")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

/** The data of the last connection is not erased yet, so the section offers no connect form. */
export const StillErasing = meta.story({
	args: { connection: undefined, nextAction: "NONE", noActionReason: "ERASING" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus is still erasing the data")).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "Server URL" })).not.toBeInTheDocument();
	},
});

/** Connected and healthy: the stored key is accepted, with its name, its last use and its expiry. */
export const Connected = meta.story({
	args: {
		connection,
		apiKeyStatus: healthyToken,
	},
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check connection" }));
		await expect(args.checkConnection.onCheck).toHaveBeenCalledOnce();
		await expect(args.onReplaceToken).not.toHaveBeenCalled();
		canvas.getByText(/outline accepts this key/iu);
		canvas.getByText(/hephaestus mirror/iu);
		canvas.getByText(/…9f2c/u);
		canvas.getByText(/expires in \d+ days \(on /iu);
		// A key that works is one row: its form opens on request.
		await expect(canvas.getByRole("button", { name: "Replace key" })).toBeVisible();
		await expect(canvas.queryByLabelText("New API key")).toBeNull();
		// The way out and the sync are other sections of the level.
		await expect(canvas.queryByRole("button", { name: /disconnect|sync now/iu })).toBeNull();
	},
});

/** The server does not answer at its address any more, so the section knows nothing about the key. It says how to follow. */
export const ServerMoved = meta.story({
	args: {
		connection,
		tokenState: {
			status: "error",
			error: new Error("Outline does not answer"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t check the Outline API key")).toBeVisible();
		await userEvent.click(
			canvas.getByRole("button", { name: "Does your Outline have a new address?" }),
		);
		await expect(canvas.getByText(/approve the new address/u)).toBeVisible();
		await expect(canvas.getByText(/the answers from Hephaestus that used them/u)).toBeVisible();
		await expect(canvas.queryByText(/outline accepts this key/iu)).not.toBeInTheDocument();
	},
});

/** A key created without an expiry — nothing to warn about, so it stays a muted fact. */
export const TokenNeverExpires = meta.story({
	args: {
		connection,
		apiKeyStatus: { accepted: true, name: "Hephaestus mirror", last4: "9f2c" },
	},
	play: async ({ canvas }) => {
		canvas.getByText(/never expires/iu);
		await expect(canvas.queryByText(/cannot be rotated/iu)).not.toBeInTheDocument();
	},
});

/**
 * Inside the 14-day window: Outline keys cannot be rotated through the API, so the only fix is a
 * human creating a fresh key and re-entering it. The UI says exactly that.
 */
export const TokenExpiringSoon = meta.story({
	args: {
		connection,
		apiKeyStatus: { ...healthyToken, expiresAt: daysAfter(5) },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/this api key expires in [45] days/iu)).toBeVisible();
		const instructions = canvas.getByText(/cannot be rotated through the api/iu);
		await expect(instructions).toBeVisible();
		await expect(within(instructions).getByText("Settings → API keys")).toBeVisible();
	},
});

/**
 * Outline rejects the stored key: the mirror waits until an admin enters a new key, which keeps it.
 * The form stands open, and nothing closes it.
 */
export const TokenRejected = meta.story({
	args: {
		connection,
		apiKeyStatus: { accepted: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText(/outline no longer accepts this key/iu);
		canvas.getByText(/your collections and mirrored documents stay/iu);
		await expect(canvas.queryByText(/expires in/iu)).not.toBeInTheDocument();
		await expect(canvas.getByLabelText("New API key")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Cancel" })).toBeNull();
	},
});

/**
 * A new key replaces the stored one on the same connection; nothing is disconnected. The form
 * leaves when the key is stored, and the button that opened it keeps the focus.
 */
export const ReplaceKey = meta.story({
	args: {
		connection,
		apiKeyStatus: healthyToken,
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Replace key" }));
		await expect(canvas.getByRole("button", { name: "Replace key" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await userEvent.type(canvas.getByLabelText("New API key"), "ol_api_new{Enter}");
		await expect(args.onReplaceToken).toHaveBeenCalledWith("ol_api_new");
		await waitFor(async () => expect(canvas.queryByLabelText("New API key")).toBeNull());
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Replace key" })).toHaveFocus(),
		);
	},
});

/** Cancel closes the form and forgets the typed key. */
export const ReplaceKeyCancelled = meta.story({
	args: {
		connection,
		apiKeyStatus: healthyToken,
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Replace key" }));
		await userEvent.type(canvas.getByLabelText("New API key"), "ol_api_typed");
		const cancel = canvas.getByRole("button", { name: "Cancel" });
		await userEvent.click(cancel);
		await expect(canvas.queryByLabelText("New API key")).toBeNull();
		await expect(cancel).toHaveFocus();
		await expect(cancel).toHaveAccessibleName("Replace key");
		await userEvent.click(cancel);
		await expect(canvas.getByLabelText("New API key")).toHaveValue("");
		await expect(args.onReplaceToken).not.toHaveBeenCalled();
	},
});

/** The replacement is under way: the field and the button wait for its answer. */
export const ReplacingKey = meta.story({
	args: {
		connection,
		apiKeyStatus: healthyToken,
		replaceTokenPending: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Replacing key…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByLabelText("New API key")).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Cancel" })).toBeDisabled();
	},
});

/** The server refused the key and says why, under the field. */
export const ReplaceKeyRefused = meta.story({
	args: {
		connection,
		apiKeyStatus: healthyToken,
		replaceTokenError:
			"This key belongs to another Outline workspace. Use a key of the connected Outline workspace.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/belongs to another outline workspace/iu)).toBeVisible();
		await expect(canvas.getByLabelText("New API key")).toHaveAttribute("aria-invalid", "true");
	},
});

/**
 * A scoped key cannot list itself, so Outline accepts it while telling us nothing about it —
 * we claim only what we know, and never guess an expiry.
 */
export const TokenMetadataUnavailable = meta.story({
	args: {
		connection,
		apiKeyStatus: { accepted: true },
	},
	play: async ({ canvas }) => {
		canvas.getByText(/outline accepts this key/iu);
		await expect(canvas.queryByText(/never expires/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/expires in/iu)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/last used/iu)).not.toBeInTheDocument();
	},
});

/** A newer server can name an action that this build does not know: the section offers no connect form. */
export const UnrecognizedNextAction = meta.story({
	args: {
		connection: undefined,
		nextAction: "MIGRATE",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Outline is not connected" })).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

/** A newer server can name a state that this build does not know: the section says so and claims nothing else. */
export const ConnectedWithUnknownState = meta.story({
	args: {
		connection: { ...connection, state: "ARCHIVED" },
		apiKeyStatus: healthyToken,
	},
	play: async ({ canvas }) => {
		canvas.getByText("You can replace the API key only while the Outline connection is active.");
		await expect(canvas.queryByText(/resume the outline connection/iu)).toBeNull();
	},
});

export const CheckingKey = meta.story({
	args: {
		connection,
		tokenState: { status: "loading" },
	},
});

export const ConfirmAccess = meta.story({
	args: { initialServerUrl: "https://wiki.acme.dev" },
	render: (args) => (
		<CredentialChallenge returnFocusId={OUTLINE_HEADING_ID}>
			{(ask) => <WorkspaceOutlineAccess {...args} onConnect={ask} />}
		</CredentialChallenge>
	),
	play: async ({ canvas }) => {
		await userEvent.type(canvas.getByLabelText("API key"), "example-key");
		await userEvent.click(canvas.getByRole("button", { name: "Connect Outline" }));
		await expectCredentialChallenge();
	},
});

export const CheckingConnection = meta.story({
	args: {
		connection,
		tokenState: { status: "loading" },
		checkConnection: { pending: true, onCheck: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Checking…" })).toBeVisible();
		await expect(canvas.queryByText(/outline accepts this key/iu)).not.toBeInTheDocument();
	},
});
