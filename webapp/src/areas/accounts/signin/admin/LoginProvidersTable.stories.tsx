import { type ComponentProps, useState } from "react";
import { expect, fn, screen, spyOn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { SourceLabel } from "@/domain/items/SourceLabel";

import type { LoginProviderView } from "@/api/types.gen";
import {
	endStandInRequests,
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";
import { expectTableFitsItsScroller } from "@/stories/reflow";

import { LoginProvidersTable, type ProviderConfirm } from "./LoginProvidersTable";

const providers: LoginProviderView[] = [
	{
		registrationId: "github",
		type: "GITHUB",
		use: "SIGN_IN",
		displayName: "GitHub",
		baseUrl: "https://github.com",
		scopes: "read:user user:email",
		enabled: true,
		seededFromEnv: false,
		redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/github",
		createdAt: new Date("2026-05-01T00:00:00Z"),
		updatedAt: new Date("2026-05-01T00:00:00Z"),
	},
	{
		registrationId: "gitlab-acme",
		type: "GITLAB",
		use: "SIGN_IN",
		displayName: "ACME GitLab",
		baseUrl: "https://gitlab.acme.test",
		scopes: "read_user",
		enabled: false,
		seededFromEnv: false,
		redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/gitlab-acme",
		createdAt: new Date("2026-05-02T00:00:00Z"),
		updatedAt: new Date("2026-05-02T00:00:00Z"),
	},
	{
		registrationId: "outline-acme",
		type: "OUTLINE",
		use: "LINK_ONLY",
		displayName: "ACME Outline",
		baseUrl: "https://outline.acme.test",
		scopes: "read",
		enabled: true,
		seededFromEnv: false,
		redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/outline-acme",
		createdAt: new Date("2026-07-02T00:00:00Z"),
		updatedAt: new Date("2026-07-02T00:00:00Z"),
	},
];

/** The page's part: it holds the open confirmation, and drops it with the row that it names. */
function ConfirmingTable({
	onConfirmingChange,
	...props
}: ComponentProps<typeof LoginProvidersTable>) {
	const [confirming, setConfirming] = useState<ProviderConfirm | null>(props.confirming);
	const listed = props.providers.some(
		(provider) => provider.registrationId === confirming?.registrationId,
	);
	if (confirming !== null && !listed) {
		setConfirming(null);
	}
	return (
		<LoginProvidersTable
			{...props}
			confirming={confirming}
			onConfirmingChange={(next) => {
				onConfirmingChange(next);
				setConfirming(next);
			}}
		/>
	);
}

const meta = preview.meta({
	component: LoginProvidersTable,
	render: (args) => <ConfirmingTable {...args} />,
	parameters: { layout: "padded" },
	args: {
		SourceLabel,
		state: { status: "ready" },
		providers,
		pending: { changes: new Set<string>(), toggles: new Set<string>() },
		confirming: null,
		onConfirmingChange: fn(),
		dependentAccounts: { status: "ready", count: 0 },
		onEdit: fn(),
		onToggleEnabled: fn(),
		onDelete: fn(),
		onAdd: fn(),
		removedFocusId: "login-providers-heading",
	},
});

/** Copy the full redirect URI even when the field shows only part of it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("ACME GitLab");
		canvas.getByText("ACME Outline");
		// The type column shows "Outline", never the raw enum "OUTLINE".
		canvas.getByText("Outline");
		await expect(
			within(canvas.getByRole("row", { name: /ACME Outline/u })).getByText("Connect only"),
		).toBeVisible();
		await expect(
			within(canvas.getByRole("row", { name: /ACME GitLab/u })).queryByText("Connect only"),
		).toBeNull();
		await expect(canvas.queryByText("OUTLINE")).not.toBeInTheDocument();
		await expect(canvas.queryByText("GITLAB")).not.toBeInTheDocument();
		const copy = canvas.getByRole("button", { name: "Copy redirect URI for GitHub" });
		const write = spyOn(navigator.clipboard, "writeText").mockResolvedValue(undefined);
		try {
			await userEvent.click(copy);
			await expect(write).toHaveBeenCalledWith(providers[0]?.redirectUri);
			await waitFor(async () => expect(copy).toHaveAttribute("data-copied"));
			await expect(copy).toHaveFocus();
		} finally {
			write.mockRestore();
		}
	},
});

/** The redirect field shrinks so the copy button stays in reach at 320 px. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectTableFitsItsScroller(canvas.getByRole("table", { name: "Sign-in providers" }));
	},
});

/** A row mid-mutation disables its own toggle/edit/delete so concurrent edits can't race. */
export const RowBusy = meta.story({
	args: { pending: { changes: new Set<string>(), toggles: new Set(["github"]) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Edit GitHub/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("button", { name: /Edit ACME GitLab/iu })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("switch", { name: "GitHub" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** Before a disable, the confirmation says how many accounts lose their only way to sign in. */
export const ConfirmDisable = meta.story({
	args: { dependentAccounts: { status: "ready", count: 12 } },
	play: async ({ args, canvas }) => {
		const dialog = await openConfirmByKeyboard(
			canvas.getByRole("switch", { name: "GitHub" }),
			"Disable provider “GitHub”?",
			"Cancel",
			"[Space]",
		);
		await expect(
			within(dialog).getByText("12 accounts sign in only with this provider"),
		).toBeVisible();
		await expect(args.onToggleEnabled).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("button", { name: "Disable provider" }));
		await expect(args.onToggleEnabled).toHaveBeenCalledWith(
			expect.objectContaining({ registrationId: "github" }),
			false,
		);
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(canvas.getByRole("switch", { name: "GitHub" })).toHaveFocus());
	},
});

/** While the count loads, the confirmation says so and takes no answer but Cancel. */
export const ConfirmDisableWhileCounting = meta.story({
	args: { dependentAccounts: { status: "loading" } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "GitHub" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(within(dialog).getByRole("status")).toHaveTextContent(/^Counting the accounts/u);
		const confirm = within(dialog).getByRole("button", { name: "Disable provider" });
		await expect(confirm).toHaveAttribute("aria-disabled", "true");
		confirm.focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onToggleEnabled).not.toHaveBeenCalled();
	},
});

/** Enabling again takes nothing from anyone, so it asks nothing. */
export const EnableInOneStep = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "ACME GitLab" }));
		await expect(args.onToggleEnabled).toHaveBeenCalledWith(
			expect.objectContaining({ registrationId: "gitlab-acme" }),
			true,
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** A provider used only to connect accounts has no sign-in dependencies. */
export const ConfirmDelete = meta.story({
	args: { dependentAccounts: { status: "loading" } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Delete ACME Outline/iu }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(within(dialog).getByRole("heading")).toHaveTextContent(
			"Delete provider “ACME Outline”?",
		);
		await expect(dialog).toHaveTextContent(
			"People can no longer connect accounts with this provider.",
		);
		await expect(dialog).not.toHaveTextContent(/sign in|Counting the accounts/u);

		const confirm = within(dialog).getByRole("button", { name: "Delete provider" });
		await userEvent.click(confirm);
		await expect(args.onDelete).toHaveBeenCalledWith(
			expect.objectContaining({ registrationId: "outline-acme" }),
		);
	},
});

/** The organization can copy the callback address, but only the installation controls this method. */
export const DeploymentSignIn = meta.story({
	args: {
		providers: providers.map((provider) =>
			provider.registrationId === "github" ? { ...provider, seededFromEnv: true } : provider,
		),
	},
	play: async ({ canvas }) => {
		const row = within(canvas.getByRole("row", { name: /GitHub/u }));
		await expect(row.getByText("Managed by the installation")).toBeVisible();
		await expect(row.getByText("Yes")).toBeVisible();
		await expect(row.getByRole("button", { name: "Copy redirect URI for GitHub" })).toBeVisible();
		await expect(row.queryByRole("switch")).not.toBeInTheDocument();
		await expect(row.queryByRole("button", { name: /Edit|Delete/u })).not.toBeInTheDocument();
		await expect(canvas.getByRole("switch", { name: "ACME GitLab" })).toBeEnabled();
	},
});

const longName = "Verbundanmeldung".repeat(12);

/** An admin chooses the name, so a long one without spaces wraps in both confirmations. */
export const LongProviderName = meta.story({
	args: {
		providers: providers.map((provider) =>
			provider.registrationId === "github" ? { ...provider, displayName: longName } : provider,
		),
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: `Delete ${longName}` }));
		await expectFitsDialog(`Delete provider “${longName}”?`);
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await userEvent.click(canvas.getByRole("switch", { name: longName }));
		await expectFitsDialog(`Disable provider “${longName}”?`);
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(canvas.getByRole("switch", { name: longName })).toHaveFocus());
	},
});

async function expectFitsDialog(name: string) {
	const dialog = await screen.findByRole("alertdialog", { name });
	await expect(dialog.scrollWidth).toBeLessThanOrEqual(dialog.clientWidth);
}

/**
 * While the delete is in flight the row's Delete starts nothing, and it stays focusable, so a
 * confirmation dismissed mid-delete has somewhere to return focus.
 */
export const DeletePending = meta.story({
	args: { pending: { changes: new Set(["outline-acme"]), toggles: new Set<string>() } },
	play: async ({ canvas }) => {
		const toggle = canvas.getByRole("switch", { name: "ACME Outline" });
		await expect(toggle).not.toHaveAttribute("aria-busy", "true");
		await expect(toggle).toBeDisabled();
		const trigger = canvas.getByRole("button", { name: /Delete ACME Outline/iu });
		await expect(trigger).toHaveAttribute("aria-disabled", "true");
		trigger.focus();
		await expect(trigger).toHaveFocus();
	},
});

/** Empty state is not a dead end — it carries the Add-provider action. */
export const Empty = meta.story({
	args: { providers: [] },
	play: async ({ args, canvas }) => {
		canvas.getByText(/No sign-in providers yet/iu);
		await userEvent.click(canvas.getByRole("button", { name: /Add provider/iu }));
		await expect(args.onAdd).toHaveBeenCalled();
	},
});

/** Failed load → the shared error alert, with a retry. */
export const ErrorState = meta.story({
	args: {
		providers: [],
		state: {
			status: "error",
			error: { detail: "Upstream database unavailable." },
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(/We could not load sign-in providers/iu);
		canvas.getByText(/Upstream database unavailable/iu);
		await userEvent.click(canvas.getByRole("button", { name: /Retry/iu }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalled();
	},
});

/** Loading: skeleton rows inside the real table shell, so the layout doesn't jump on arrival. */
export const Loading = meta.story({
	args: { providers: [], state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("table", { name: "Sign-in providers", busy: true }),
		).toBeVisible();
	},
});

/** The page's part: the delete runs, and the list is read again without the provider. */
function DeleteThatEnds({ onDelete }: { onDelete: (provider: LoginProviderView) => void }) {
	const [state, setState] = useState({ providers, deleting: new Set<string>() });
	return (
		<div className="space-y-4">
			<h1 id="login-providers-heading" tabIndex={-1} className="text-3xl type-display">
				Sign-in providers
			</h1>
			<ConfirmingTable
				SourceLabel={SourceLabel}
				confirming={null}
				onConfirmingChange={fn()}
				dependentAccounts={{ status: "ready", count: 0 }}
				state={{ status: "ready" }}
				providers={state.providers}
				pending={{ changes: state.deleting, toggles: new Set<string>() }}
				onEdit={fn()}
				onToggleEnabled={fn()}
				onDelete={(provider) => {
					onDelete(provider);
					setState((current) => ({ ...current, deleting: new Set([provider.registrationId]) }));
					void standInRequest().then(() => {
						setState((current) => ({
							providers: current.providers.filter(
								(p) => p.registrationId !== provider.registrationId,
							),
							deleting: new Set(),
						}));
					});
				}}
				removedFocusId="login-providers-heading"
			/>
		</div>
	);
}

/**
 * Deleting from the keyboard. Escape closes only the confirmation and returns focus to the row's
 * Delete. A confirmed delete keeps focus on the action while it runs. Then the row leaves, the dialog
 * closes, and UI SDK returns focus to the neighbouring row's Delete, not to the page.
 */
export const DeleteByKeyboard = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <DeleteThatEnds onDelete={args.onDelete} />,
	play: async ({ args, canvas }) => {
		const dialog = await openConfirmByKeyboard(
			canvas.getByRole("button", { name: "Delete ACME Outline" }),
			"Delete provider “ACME Outline”?",
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Delete provider" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onDelete).toHaveBeenCalledOnce();
		await expectPendingKeepsFocus(dialog, "Deleting…");

		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Delete ACME GitLab" })).toHaveFocus(),
		);
		await expectDismissed("alertdialog");
		await expect(canvas.queryByRole("button", { name: "Delete ACME Outline" })).toBeNull();
	},
});

/**
 * A confirmation dismissed while the delete runs returns focus to the row's Delete, which stays
 * focusable. When the row then leaves, focus goes to the page's heading.
 */
export const DismissedWhileDeleting = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <DeleteThatEnds onDelete={args.onDelete} />,
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", { name: "Delete ACME Outline" });
		const dialog = await openConfirmByKeyboard(trigger, "Delete provider “ACME Outline”?");
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await expect(dialog.isConnected).toBe(false);
		await waitFor(async () => expect(trigger).toHaveFocus());

		endStandInRequests();
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Sign-in providers" })).toHaveFocus(),
		);
	},
});

export const FigmaCallback = meta.story({
	args: {
		providers: [
			{
				registrationId: "figma",
				type: "FIGMA",
				use: "SIGN_IN",
				displayName: "Figma",
				enabled: true,
				seededFromEnv: true,
				baseUrl: "https://www.figma.com",
				scopes: "current_user:read file_content:read file_versions:read",
				redirectUri: "https://public.example/api/login/oauth2/code/figma",
				createdAt: new Date("2026-10-24"),
				updatedAt: new Date("2026-10-24"),
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByLabelText("Redirect URI for Figma")).toHaveValue(
			"https://public.example/api/login/oauth2/code/figma",
		);
		canvas.getByRole("button", { name: "Copy redirect URI for Figma" });
	},
});
