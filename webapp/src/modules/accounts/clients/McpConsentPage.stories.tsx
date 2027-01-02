import { useState } from "react";
import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";
import { expectNoPageOverflow } from "@/stories/reflow";

import { McpConsentPage, type McpConsentPageProps } from "./McpConsentPage";

const request = {
	clientHost: "claude.ai",
	clientName: "Claude Code",
	redirectHost: "127.0.0.1",
	loopbackRedirect: true,
	workspaceName: "Practice Lab",
	scopes: ["practices:read"],
	passkeyRequired: false,
};

const passkeyRequest = {
	...request,
	scopes: ["practices:read", "practices:write"],
	passkeyRequired: true,
};

const choice = {
	chosenScopes: request.scopes,
	onScopeChange: fn(),
	onApprove: fn(),
	onRefuse: fn(),
};

const meta = preview.meta({
	component: McpConsentPage,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	tags: ["page"],
	args: { state: { ...choice, status: "ready", request } },
});

export const Ready = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		const heading = canvas.getByRole("heading", {
			name: /Allow .*Claude Code.* to access .*Practice Lab.*\?/u,
		});
		await expect(heading.closest("[data-agent-hidden]")).not.toBeNull();
		await expect(canvas.getByText(request.clientHost)).toBeVisible();
		await expect(canvas.queryByText("New")).toBeNull();
		await expect(canvas.getByText(/Allow access only if you started this sign-in/u)).toBeVisible();
		await expect(canvas.queryByText(/cannot read private conversations/u)).toBeNull();
		await expect(canvas.queryByText(request.redirectHost)).toBeNull();
		const details = canvas.getByRole("button", { name: "Details about this connection" });
		await userEvent.click(details);
		await expect(canvas.getByText(request.redirectHost)).toBeVisible();
		await expect(canvas.getByText(/cannot read private conversations/u)).toBeVisible();
		await expect(canvas.getByText(request.clientName)).toBeVisible();
		await userEvent.click(details);
		const read = canvas.getByRole("button", { name: "Details for Read practices and reviews" });
		await userEvent.click(read);
		await expect(canvas.getByText(/answers visible to workspace admins/u)).toBeVisible();
		await userEvent.click(read);
		await expect(
			canvas.getByRole("button", { name: "Allow" }).closest("[data-agent-hidden]"),
		).not.toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Allow" }));
		if (args.state.status === "ready") {
			await expect(args.state.onApprove).toHaveBeenCalledOnce();
		}
	},
});

function ChoosingScopes({ state, ...props }: McpConsentPageProps) {
	const [chosen, setChosen] = useState(state.status === "ready" ? state.chosenScopes : []);
	return (
		<McpConsentPage
			{...props}
			state={
				state.status === "ready"
					? {
							...state,
							chosenScopes: chosen,
							onScopeChange: (scope, isChosen) => {
								setChosen(
									isChosen ? [...chosen, scope] : chosen.filter((other) => other !== scope),
								);
							},
						}
					: state
			}
		/>
	);
}

const allScopes = ["practices:read", "practices:write", "practices:publish"];

/** The new connection asks for publication. The existing connections keep their permissions. */
export const AdditionalPermission = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: {
				...request,
				scopes: allScopes,
				currentScopes: ["practices:read", "practices:write"],
			},
			chosenScopes: allScopes,
		},
	},
	render: (args) => <ChoosingScopes {...args} />,
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getAllByText("Already allowed")).toHaveLength(2);
		await expect(canvas.getByText("New")).toBeVisible();
		await expect(canvas.getByText(/Included with Change practices/u)).toBeVisible();
		await expect(canvas.getByText(/Publish drafts without testing/u)).toBeVisible();
		const details = canvas.getByRole("button", { name: "Details for Change practices" });
		await userEvent.click(details);
		await expect(canvas.getByText(/Create, edit or delete drafts/u)).toBeVisible();
		await userEvent.click(details);
		// The summary says everything about this one, so there is nothing to open.
		await expect(
			canvas.queryByRole("button", { name: "Details for Publish and use practice versions" }),
		).toBeNull();
		const publish = canvas.getByRole("checkbox", {
			name: "Publish and use practice versions New",
		});
		await userEvent.click(publish);
		await expect(publish).not.toBeChecked();
		await userEvent.click(publish);
		await userEvent.click(canvas.getByRole("button", { name: "Deny" }));
		if (args.state.status === "ready") {
			await expect(args.state.onRefuse).toHaveBeenCalledOnce();
			await expect(args.state.onApprove).not.toHaveBeenCalled();
		}
	},
});

/** The client asks only for write access. Reading comes with it and has no separate choice. */
export const ChangeIncludesRead = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: { ...request, scopes: ["practices:write"] },
			chosenScopes: ["practices:write"],
		},
	},
	render: (args) => <ChoosingScopes {...args} />,
	play: async ({ canvas, userEvent }) => {
		const read = canvas.getByRole("checkbox", { name: "Read practices and reviews" });
		await expect(read).toBeChecked();
		await expect(read).toBeDisabled();
		await expect(canvas.getByText(/Included with Change practices.*code excerpts/u)).toBeVisible();
		const change = canvas.getByRole("checkbox", { name: "Change practices" });
		await userEvent.click(change);
		await expect(read).not.toBeChecked();
		await expect(read).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Allow" })).toBeDisabled();
		await userEvent.click(change);
		await expect(read).toBeChecked();
	},
});

/** Each permission has its own choice, and only the account's choice reaches the client. */
export const SeveralPermissions = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: {
				...request,
				loopbackRedirect: false,
				redirectHost: "client.example",
				scopes: allScopes,
			},
			chosenScopes: allScopes,
		},
	},
	render: (args) => <ChoosingScopes {...args} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("client.example")).toBeVisible();
		await expect(canvas.queryByText(/on this computer/u)).toBeNull();
		const changeDetails = canvas.getByRole("button", { name: "Details for Change practices" });
		await userEvent.click(changeDetails);
		await expect(canvas.getByText(/Turn shared or private conversations on or off/u)).toBeVisible();
		await expect(canvas.getByText(/Tests can incur model costs/u)).toBeVisible();
		await expect(canvas.getByText(/People see this immediately/u)).toBeVisible();
		await userEvent.click(changeDetails);
		const readPractices = canvas.getByRole("checkbox", { name: "Read practices and reviews" });
		await expect(readPractices).toBeChecked();
		await expect(readPractices).toBeDisabled();

		await userEvent.click(
			canvas.getByRole("checkbox", { name: "Publish and use practice versions" }),
		);
		await expect(canvas.getByRole("checkbox", { name: "Change practices" })).toBeChecked();
		await userEvent.click(canvas.getByRole("checkbox", { name: "Change practices" }));
		await expect(readPractices).toBeChecked();
		await expect(readPractices).toBeEnabled();
		await expect(canvas.queryByText(/Included with Change practices/u)).toBeNull();

		await userEvent.click(readPractices);
		await expect(canvas.getByText(/Choose at least one permission/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Allow" })).toBeDisabled();

		await userEvent.click(readPractices);
		await expect(canvas.getByRole("button", { name: "Allow" })).toBeEnabled();
	},
});

/** The client chooses its host and its name, and neither may widen the page or push an answer out of it. */
export const LongNamesOnAPhone = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: {
				...passkeyRequest,
				clientHost: `${"agent-".repeat(9)}client.example`,
				clientName: "Client".repeat(16),
				redirectHost: `${"callback-".repeat(6)}client.example`,
				workspaceName: "Practice".repeat(10),
			},
			passkey: { status: "confirm" },
		},
	},
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expect(canvas.getByRole("button", { name: "Deny" })).toBeVisible();
	},
});

export const NotAdmin = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: { ...request, refusal: "NOT_ADMIN" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Workspace admin access required")).toBeVisible();
		await expect(canvas.queryByText(/Allow access only/u)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Allow" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: "Deny" })).toBeEnabled();
	},
});

/** Passkey recovery is pending, so the account cannot lend its passkey to a client. */
export const RecoveryPending = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: { ...request, refusal: "PASSKEY_RECOVERY_PENDING" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Finish passkey recovery")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Allow" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The workspace requires an admin passkey: Allow runs the passkey confirmation first. */
export const NeedsPasskey = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: passkeyRequest,
			chosenScopes: passkeyRequest.scopes,
			passkey: { status: "confirm" },
		},
	},
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.queryByRole("alert")).toBeNull();
		await expect(canvas.getByText(/90 days of inactivity/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Allow with passkey" }));
		if (args.state.status === "ready") {
			await expect(args.state.onApprove).toHaveBeenCalledOnce();
		}
	},
});

/** The browser's passkey prompt is open. */
export const PasskeyInProgress = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: passkeyRequest,
			chosenScopes: passkeyRequest.scopes,
			passkey: { status: "confirm" },
			pending: "passkey",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Waiting for your passkey…")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Deny" })).toBeDisabled();
	},
});

/** The prompt was closed or the server refused the passkey; Allow tries again. */
export const PasskeyFailed = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: passkeyRequest,
			chosenScopes: passkeyRequest.scopes,
			passkey: {
				status: "confirm",
				error: "The passkey check did not finish. Try again when you’re ready.",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Passkey verification failed")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Allow with passkey" })).toBeEnabled();
	},
});

/** The account has no passkey yet, so it adds one before it can allow. */
export const NeedsAPasskeyAdded = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: passkeyRequest,
			chosenScopes: passkeyRequest.scopes,
			passkey: { status: "add", onAdd: fn() },
		},
	},
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Allow with passkey" })).toBeDisabled();
		await userEvent.click(canvas.getByRole("button", { name: "Add a passkey" }));
		if (args.state.status === "ready" && args.state.passkey?.status === "add") {
			await expect(args.state.passkey.onAdd).toHaveBeenCalledOnce();
		}
	},
});

export const PasskeyUnsupported = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: passkeyRequest,
			chosenScopes: passkeyRequest.scopes,
			passkey: { status: "unsupported" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This browser cannot use passkeys")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Allow with passkey" })).toBeDisabled();
	},
});

/** The passkey confirmed and the server allowed the client; the browser leaves for it. */
export const AllowedWithPasskey = meta.story({
	args: {
		state: {
			...choice,
			status: "ready",
			request: passkeyRequest,
			chosenScopes: passkeyRequest.scopes,
			passkey: { status: "confirm" },
			pending: "approve",
		},
	},
});

export const Approving = meta.story({
	args: {
		state: { ...choice, status: "ready", request, pending: "approve" },
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Error = meta.story({
	args: {
		state: { status: "error", message: "Check your connection, then try again.", onRetry: fn() },
	},
});

export const Expired = meta.story({
	args: { state: { status: "gone" } },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<McpConsentPage
					{...args}
					state={
						updated
							? args.state
							: { status: "error", message: "We could not load the request", onRetry: fn() }
					}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "Request no longer available", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
	},
});

export const InvalidRedirect = meta.story({
	args: { state: { status: "invalid", reason: "INVALID_REDIRECT_URI" } },
});

/** The sign-in is older than the server allows for approving, so it asks to confirm access first. */
export const AsksForARecentSignIn = meta.story({
	args: {
		confirmAccess: {
			open: true,
			onOpenChange: fn(),
			state: {
				status: "ready" as const,
				providers: [
					{
						registrationId: "github",
						displayName: "GitHub",
					},
				],
			},
			maxAgeSeconds: 300,
			onSignIn: fn(),
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await expect(
			within(dialog).getByRole("button", { name: "Continue with GitHub" }),
		).toBeVisible();
	},
});
