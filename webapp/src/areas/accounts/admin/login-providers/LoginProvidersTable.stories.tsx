import { type ComponentProps, useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { LoginProviderView } from "@/api/types.gen";
import {
	endStandInRequests,
	expectPendingKeepsFocus,
	openConfirmByKeyboard,
	standInRequest,
} from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";

import { LoginProvidersTable, type ProviderConfirm } from "./LoginProvidersTable";

const providers: LoginProviderView[] = [
	{
		registrationId: "github",
		type: "GITHUB",
		displayName: "GitHub",
		baseUrl: "https://github.com",
		scopes: "read:user user:email",
		enabled: true,
		seededFromEnv: true,
		redirectUri: "https://hephaestus.example.com/api/login/oauth2/code/github",
		createdAt: new Date("2026-05-01T00:00:00Z"),
		updatedAt: new Date("2026-05-01T00:00:00Z"),
	},
	{
		registrationId: "gitlab-acme",
		type: "GITLAB",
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
	tags: ["autodocs"],
	args: {
		pending: false,
		providers,
		loading: false,
		isError: false,
		mutatingIds: new Set<string>(),
		confirming: null,
		onConfirmingChange: fn(),
		dependentAccounts: { status: "ready", count: 0 },
		onEdit: fn(),
		onToggleEnabled: fn(),
		onDelete: fn(),
		onAdd: fn(),
		onRetry: fn(),
		removedFocusId: "login-providers-heading",
	},
});

/**
 * Populated, including an env-seeded row (badged "Seeded"). Provider types render as human labels —
 * never the raw `GITHUB` / `OUTLINE` enum — and each row exposes its redirect URI as a readonly,
 * copyable field for registering on the upstream OAuth app.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("ACME GitLab");
		canvas.getByText("ACME Outline");
		// The type column shows "Outline", never the raw enum "OUTLINE".
		canvas.getByText("Outline");
		await expect(canvas.queryByText("OUTLINE")).not.toBeInTheDocument();
		await expect(canvas.queryByText("GITLAB")).not.toBeInTheDocument();
		// The env-seeded row carries the "Seeded" badge; the admin-created ones do not.
		canvas.getByText("Seeded");
		canvas.getByRole("button", { name: /Copy redirect URI for GitHub/iu });
	},
});

/** A row mid-mutation disables its own toggle/edit/delete so concurrent edits can't race. */
export const RowBusy = meta.story({
	args: { mutatingIds: new Set(["github"]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Edit GitHub/iu })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: /Edit ACME GitLab/iu })).toBeEnabled();
		await expect(canvas.getByRole("switch", { name: /Disable GitHub/iu })).toHaveAttribute(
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
			canvas.getByRole("switch", { name: "Disable GitHub" }),
			"Disable login provider “GitHub”?",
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
		await waitFor(async () =>
			expect(canvas.getByRole("switch", { name: "Disable GitHub" })).toHaveFocus(),
		);
	},
});

/** While the count loads, the confirmation says so and takes no answer but Cancel. */
export const ConfirmDisableWhileCounting = meta.story({
	args: { dependentAccounts: { status: "loading" } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "Disable GitHub" }));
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
		await userEvent.click(canvas.getByRole("switch", { name: "Enable ACME GitLab" }));
		await expect(args.onToggleEnabled).toHaveBeenCalledWith(
			expect.objectContaining({ registrationId: "gitlab-acme" }),
			true,
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
	},
});

/** Deleting is a destructive, irreversible action: one hoisted dialog, destructive confirm button. */
export const ConfirmDelete = meta.story({
	args: { dependentAccounts: { status: "ready", count: undefined } },
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Delete ACME Outline/iu }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(within(dialog).getByRole("heading")).toHaveTextContent(
			"Delete login provider “ACME Outline”?",
		);
		await expect(
			within(dialog).getByText("1 to 4 accounts sign in only with this provider"),
		).toBeVisible();

		const confirm = within(dialog).getByRole("button", { name: "Delete provider" });
		await userEvent.click(confirm);
		await expect(args.onDelete).toHaveBeenCalledWith(
			expect.objectContaining({ registrationId: "outline-acme" }),
		);
	},
});

/** The server configuration can bring any provider back, so the dialog does not call the deletion final. */
export const ConfirmDeleteNamesTheConfiguration = meta.story({
	args: { dependentAccounts: { status: "ready", count: 0 } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete GitHub" }));
		const dialog = await screen.findByRole("alertdialog");
		await expect(dialog).toHaveTextContent(
			"the next start of the server can add it again and turn it on",
		);
		await expect(dialog).not.toHaveTextContent("You cannot undo this");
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
		await expectFitsDialog(`Delete login provider “${longName}”?`);
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await userEvent.click(canvas.getByRole("switch", { name: `Disable ${longName}` }));
		await expectFitsDialog(`Disable login provider “${longName}”?`);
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
	args: { mutatingIds: new Set(["outline-acme"]) },
	play: async ({ canvas }) => {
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
		canvas.getByText(/No login providers yet/iu);
		await userEvent.click(canvas.getByRole("button", { name: /Add provider/iu }));
		await expect(args.onAdd).toHaveBeenCalled();
	},
});

/** Failed load → the shared error alert, with a retry. */
export const ErrorState = meta.story({
	args: {
		providers: [],
		isError: true,
		error: { detail: "Upstream database unavailable." },
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(/We could not load login providers/iu);
		canvas.getByText(/Upstream database unavailable/iu);
		await userEvent.click(canvas.getByRole("button", { name: /Retry/iu }));
		await expect(args.onRetry).toHaveBeenCalled();
	},
});

/** Loading: skeleton rows inside the real table shell, so the layout doesn't jump on arrival. */
export const Loading = meta.story({
	args: { providers: [], loading: true },
});

/** The page's part: the delete runs, and the list is read again without the provider. */
function DeleteThatEnds({ onDelete }: { onDelete: (provider: LoginProviderView) => void }) {
	const [state, setState] = useState({ providers, deleting: new Set<string>() });
	return (
		<div className="space-y-4">
			<h1 id="login-providers-heading" tabIndex={-1} className="text-2xl font-semibold">
				Login providers
			</h1>
			<ConfirmingTable
				confirming={null}
				onConfirmingChange={fn()}
				dependentAccounts={{ status: "ready", count: 0 }}
				pending={false}
				providers={state.providers}
				loading={false}
				isError={false}
				mutatingIds={state.deleting}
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
			"Delete login provider “ACME Outline”?",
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
		const dialog = await openConfirmByKeyboard(trigger, "Delete login provider “ACME Outline”?");
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await expect(dialog.isConnected).toBe(false);
		await waitFor(async () => expect(trigger).toHaveFocus());

		endStandInRequests();
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Login providers" })).toHaveFocus(),
		);
	},
});

export const FigmaCallback = meta.story({
	args: {
		providers: [
			{
				registrationId: "figma",
				type: "FIGMA",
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
