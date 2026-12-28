import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { InlinePasskeyPrompt } from "./InlinePasskeyPrompt";

const passkeys = {
	assuranceEnforced: true,
	instanceAdminRequired: false,
	workspaceAdminRequired: true,
	recoveryRequired: false,
	protectionEnabled: false,
	verified: false,
	credentials: [{ id: "orbit-passkey", label: "Personal device" }],
};

const meta = preview.meta({
	component: InlinePasskeyPrompt,
	args: {
		state: { status: "ready", passkeys },
		supported: true,
		onRegister: fn(),
		onVerify: fn(),
	},
});

export const Confirm = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Confirm with passkey" }));
		await expect(args.onVerify).toHaveBeenCalledOnce();
	},
});
export const Add = meta.story({
	args: { state: { status: "ready", passkeys: { ...passkeys, credentials: [] } } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add passkey" }));
		await expect(args.onRegister).toHaveBeenCalledWith("");
	},
});
export const Checking = meta.story({ args: { state: { status: "loading" } } });
export const Waiting = meta.story({ args: { pendingAction: "verify" } });
export const Unsupported = meta.story({ args: { supported: false } });
export const Unavailable = meta.story({
	args: {
		state: {
			status: "error",
			error: new Error("Passkeys unavailable"),
			pending: false,
			onRetry: fn(),
		},
	},
});
export const Refused = meta.story({
	args: { operationError: "The passkey check did not finish. Try again when you’re ready." },
});
