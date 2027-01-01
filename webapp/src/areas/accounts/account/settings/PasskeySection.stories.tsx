import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { PasskeySection } from "./PasskeySection";

const status = {
	assuranceEnforced: true,
	protectionEnabled: false,
	recoveryRequired: false,
	instanceAdminRequired: true,
	workspaceAdminRequired: false,
	verified: false,
	credentials: [],
};
const meta = preview.meta({
	component: PasskeySection,
	args: {
		state: { status: "ready", passkeys: status },
		supported: true,
		onRegister: fn(),
		onVerify: fn(),
		onProtection: fn(),
		onRemove: fn(),
		onCreateRecoveryCodes: fn(),
		onRecover: fn(),
	},
});
export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("No passkeys yet. Add one to protect admin access."),
		).toBeVisible();
	},
});
/** The name comes after the press, and before the browser asks for the device. */
export const AddPasskey = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add passkey" }));
		const dialog = within(await screen.findByRole("dialog", { name: "Add a passkey" }));
		await expect(dialog.getByText(/signs you out of your other sessions/u)).toBeVisible();
		await userEvent.type(dialog.getByRole("textbox", { name: "Passkey name" }), "Laptop{Enter}");
		await expect(args.onRegister).toHaveBeenCalledWith("Laptop");
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull());
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorState = meta.story({
	name: "Error",
	args: { state: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry (passkeys)" }));
		if (args.state.status !== "error") {
			throw new Error("Expected a failed read.");
		}
		await expect(args.state.onRetry).toHaveBeenCalledOnce();
	},
});
export const OperationFailed = meta.story({
	args: { operationError: "The passkey check did not finish. Try again when you’re ready." },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("The passkey check did not finish.");
		await expect(canvas.queryByRole("button", { name: "Retry (passkeys)" })).toBeNull();
	},
});
export const RefreshFailed = meta.story({
	args: {
		state: { status: "error", error: { status: 503 }, pending: true, onRetry: fn() },
		recoveryCodes: ["k3Jx-0001"],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying… (passkeys)" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("list", { name: "Recovery codes" })).toBeVisible();
	},
});
export const Recovery = meta.story({
	args: { state: { status: "ready", passkeys: { ...status, recoveryRequired: true } } },
});
/**
 * One passkey, not confirmed recently, with the personal protection enrolling turned on. Confirming
 * comes first; every change waits for it, adding a second passkey too, and stays focusable so its
 * reason can be read.
 */
export const Enrolled = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: {
				...status,
				assuranceEnforced: true,
				protectionEnabled: true,
				credentials: [{ id: "test-credential", label: "Personal device" }],
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		const verify = canvas.getByRole("button", { name: "Verify passkey" });
		const register = canvas.getByRole("button", { name: "Add passkey" });
		await expect(verify).toBeEnabled();
		await expect(register).toHaveAttribute("aria-disabled", "true");
		await expect(register).toHaveAccessibleDescription(
			/Confirm it’s you with one of your passkeys/u,
		);
		await expect(canvas.getByRole("button", { name: "Remove Personal device" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		// A passkey is a grant to sign in, so page tools never see its controls (ADR 0170 decision 4).
		await expect(register).toHaveAttribute("data-agent-hidden");
		await expect(canvas.getByRole("button", { name: "Remove Personal device" })).toHaveAttribute(
			"data-agent-hidden",
		);
		await userEvent.click(verify);
		await expect(args.onVerify).toHaveBeenCalledOnce();
	},
});
/** Confirmed recently: no confirm step, and adding, removing and new codes are open. */
export const Verified = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: {
				...status,
				verified: true,
				assuranceEnforced: true,
				protectionEnabled: true,
				credentials: [
					{ id: "test-credential", label: "Personal device" },
					{ id: "second-credential", label: "Phone" },
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Verify passkey" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Add passkey" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Remove Phone" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Create new recovery codes" })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: "Create new recovery codes" })).toHaveAttribute(
			"data-agent-hidden",
		);
	},
});
const lastPasskey = [{ id: "test-credential", label: "Personal device" }];

/** The last passkey, confirmed recently, while personal protection is on: it stays, and says why. */
export const LastPasskeyProtected = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: { ...status, verified: true, protectionEnabled: true, credentials: lastPasskey },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const remove = canvas.getByRole("button", { name: "Remove Personal device" });
		await expect(remove).toHaveAttribute("aria-disabled", "true");
		await expect(remove).toHaveAccessibleDescription(
			"Turn off personal admin protection before you remove your last passkey.",
		);
		await userEvent.click(remove);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/**
 * The last passkey, confirmed recently, with personal protection off. It can go, after a confirmation
 * that says what stops working.
 */
export const LastPasskeyRemovable = meta.story({
	args: {
		state: { status: "ready", passkeys: { ...status, verified: true, credentials: lastPasskey } },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Remove Personal device" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent(/This is your last passkey\./u);
		await expect(dialog).toHaveTextContent(/until you add and verify a new one/u);
		await userEvent.click(within(dialog).getByRole("button", { name: "Remove last passkey" }));
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument());
	},
});

/** The last passkey during recovery: recovery ends with a verified passkey, so this one stays. */
export const LastPasskeyDuringRecovery = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: { ...status, verified: true, recoveryRequired: true, credentials: lastPasskey },
		},
	},
	play: async ({ canvas }) => {
		const remove = canvas.getByRole("button", { name: "Remove Personal device" });
		await expect(remove).toHaveAttribute("aria-disabled", "true");
		await expect(remove).toHaveAccessibleDescription(/Recovery is active\./u);
	},
});

/** New recovery codes, shown once, with a way to copy them all. */
export const RecoveryCodesShown = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: {
				...status,
				verified: true,
				credentials: [{ id: "test-credential", label: "Personal device" }],
			},
		},
		recoveryCodes: ["k3Jx-0001", "k3Jx-0002", "k3Jx-0003"],
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Recovery codes" });
		await expect(within(list).getAllByRole("listitem")).toHaveLength(3);
		await expect(canvas.getByRole("button", { name: "Copy codes" })).toBeVisible();
	},
});
export const Pending = meta.story({ args: { pendingAction: "register" } });
export const Unsupported = meta.story({ args: { supported: false } });

export const LongCredentialName = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: {
				assuranceEnforced: true,
				protectionEnabled: true,
				recoveryRequired: false,
				instanceAdminRequired: true,
				workspaceAdminRequired: false,
				verified: true,
				credentials: [
					{
						id: "long",
						label:
							"Personal workstation with a hardware security key and a long device name for admin access",
					},
				],
			},
		},
	},
});

export const AssuranceDisabled = meta.story({
	args: {
		state: {
			status: "ready",
			passkeys: {
				...status,
				assuranceEnforced: false,
				protectionEnabled: true,
				credentials: lastPasskey,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Verify passkey" })).toBeNull();
		await expect(canvas.queryByText("Recently confirmed.")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Add passkey" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(
			canvas.getByRole("switch", { name: "Personal admin protection" }),
		).not.toHaveAttribute("aria-disabled", "true");
	},
});

/** A code that nobody sent yet survives closing the disclosure. The code goes once recovery starts. */
export const RecoverWithACode = meta.story({
	args: { state: { status: "ready", passkeys: { ...status, credentials: lastPasskey } } },
	play: async ({ args, canvas, userEvent }) => {
		const summary = canvas.getByRole("button", { name: "Recover passkeys" });
		await expect(canvas.queryByLabelText("Recovery code")).toBeNull();
		await userEvent.click(summary);
		await userEvent.type(canvas.getByLabelText("Recovery code"), "test-recovery");
		await userEvent.click(summary);
		await waitFor(async () => expect(canvas.queryByLabelText("Recovery code")).toBeNull());
		await expect(summary).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const code = canvas.getByLabelText("Recovery code");
		await expect(code).toHaveValue("test-recovery");
		await expect(code).toHaveAttribute("type", "password");
		await expect(code).toHaveAttribute("data-agent-secret");

		const start = canvas.getByRole("button", { name: "Start recovery" });
		await expect(start).toHaveAttribute("data-agent-hidden");
		await userEvent.click(start);
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
		await waitFor(async () => expect(start).toHaveFocus());
		await expect(code).toHaveValue("test-recovery");
		await expect(args.onRecover).not.toHaveBeenCalled();

		await userEvent.click(start);
		const again = within(await screen.findByRole("alertdialog"));
		await userEvent.click(again.getByRole("button", { name: "Start recovery" }));
		await expect(args.onRecover).toHaveBeenCalledWith("test-recovery");
		await waitFor(async () => expect(code).toHaveFocus());
		await expect(code).toHaveValue("");
	},
});
