import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { daysAfter } from "@/stories/story-clock";
import { nextFrame } from "@/test/async";

import {
	DangerZoneSection,
	type DataExportState,
	type DeliveredRecordsState,
} from "./DangerZoneSection";

const noDeliveries: DeliveredRecordsState = { status: "ready", items: [] };

const exportIn = (
	state: DataExportState,
	downloading = false,
	delivered: DeliveredRecordsState = noDeliveries,
	downloadingDelivered?: string,
) => ({
	state,
	downloading,
	onRequest: fn(),
	onDownload: fn(),
	delivered,
	downloadingDelivered,
	onDownloadDelivered: fn(),
});

const deliveredRecords: DeliveredRecordsState = {
	status: "ready",
	items: [{ id: "11111111-1111-1111-1111-111111111111", expiresAt: daysAfter(2) }],
};

const noSignInAsked = {
	open: false,
	onOpenChange: fn(),
	state: {
		status: "ready" as const,
		providers: [
			{
				registrationId: "github",
				providerType: "GITHUB",
				use: "SIGN_IN" as const,
				displayName: "GitHub",
			},
		],
	},
	onSignIn: fn(),
};

const meta = preview.meta({
	component: DangerZoneSection,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		dataExport: exportIn("idle"),
		deletion: {
			available: true,
			deleting: false,
			solelyOwned: { status: "ready", items: [] },
			onDelete: fn(),
			confirmation: noSignInAsked,
		},
	},
});

/** No export asked for yet. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// In the page before the request, so a screen reader announces each step of the export.
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
		await expect(canvas.getByRole("button", { name: "Request export" })).toHaveAttribute(
			"data-agent-confirm",
			"Starts an export of your personal data, which you can then download.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Request export" }));
		await expect(args.dataExport.onRequest).toHaveBeenCalledOnce();
	},
});

/** The request is on its way to the server. */
export const RequestingExport = meta.story({
	args: { dataExport: exportIn("requesting") },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Requesting export…");
		await expect(canvas.getByRole("button", { name: "Requesting…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The server prepares the export; the page reads its status every two seconds. */
export const PreparingExport = meta.story({
	args: { dataExport: exportIn("preparing") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/preparing your export/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Preparing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The export is ready: Download saves it as a JSON file. */
export const ExportReady = meta.story({
	args: { dataExport: exportIn("ready") },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Download" }));
		await expect(args.dataExport.onDownload).toHaveBeenCalledOnce();
	},
});

export const Downloading = meta.story({
	args: { dataExport: exportIn("ready", true) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Downloading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The server still works on the export after three minutes: the page stops waiting. */
export const ExportStalled = meta.story({
	args: { dataExport: exportIn("stalled") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/taking longer than expected/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Request export again" })).toBeEnabled();
	},
});

/** The server could not prepare the export, or it expired. */
export const ExportFailed = meta.story({
	args: { dataExport: exportIn("failed") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/could not prepare your export/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Request export again" })).toBeEnabled();
	},
});

/** Deletion waits for the exact confirmation phrase. */
export const ConfirmDeletion = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// Deleting an account has no reverse, so page tools never see it (ADR 0170 decision 4).
		await expect(canvas.getByRole("button", { name: "Delete account" })).toHaveAttribute(
			"data-agent-hidden",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		const confirm = dialog.getByRole("button", { name: "Delete account" });
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my acc");
		await expect(confirm).toBeDisabled();
		await userEvent.type(dialog.getByLabelText("Confirmation phrase"), "ount");
		await userEvent.click(confirm);
		await expect(args.deletion.onDelete).toHaveBeenCalledOnce();
	},
});

/**
 * The reader is the only owner of an active and of a suspended workspace. The confirmation says what the
 * deletion leaves behind and links to the members who could take over, and it still deletes the account.
 */
export const DeleteAsTheOnlyOwner = meta.story({
	args: {
		deletion: {
			available: true,
			deleting: false,
			solelyOwned: {
				status: "ready",
				items: [
					{ slug: "aet", name: "AET", membersOpen: true },
					{ slug: "spring-school", name: "Spring School", membersOpen: false },
				],
			},
			onDelete: fn(),
			confirmation: noSignInAsked,
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(dialog.getByText("You are the only owner of 2 workspaces"));
		await expect(dialog.getByText(/nobody can delete them or change who owns them/u)).toBeVisible();
		await expect(dialog.getByRole("link", { name: "Members of AET" })).toHaveAttribute(
			"href",
			"/w/aet/admin/members",
		);
		// A suspended workspace opens no Members page.
		await expect(dialog.getByText("Spring School (suspended)")).toBeVisible();
		await expect(dialog.getAllByRole("link")).toHaveLength(1);
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await expect(args.deletion.onDelete).toHaveBeenCalledOnce();
	},
});

/** The reader opened the confirmation before the workspaces are in. The check does not hold the deletion back. */
export const DeleteWhileCheckingOwnership = meta.story({
	args: {
		deletion: {
			available: true,
			deleting: false,
			solelyOwned: { status: "loading" },
			onDelete: fn(),
			confirmation: noSignInAsked,
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(dialog.getByText("Checking which workspaces only you own…"));
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await expect(args.deletion.onDelete).toHaveBeenCalledOnce();
	},
});

const retryOwnershipCheck = fn();

/** The workspaces could not be read, so the confirmation says that it cannot name them. */
export const DeleteWhenTheOwnershipCheckFailed = meta.story({
	args: {
		deletion: {
			available: true,
			deleting: false,
			solelyOwned: {
				status: "error",
				error: new Error("Failed to fetch"),
				onRetry: retryOwnershipCheck,
				pending: false,
			},
			onDelete: fn(),
			confirmation: noSignInAsked,
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await expectSettledVisible(
			dialog.getByText("We could not check which workspaces only you own"),
		);
		// The region waits in the page, so the notice after a successful retry is announced.
		await expect(dialog.getByRole("status")).toBeEmptyDOMElement();
		await userEvent.click(dialog.getByRole("button", { name: "Retry" }));
		await expect(retryOwnershipCheck).toHaveBeenCalledOnce();
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await userEvent.click(dialog.getByRole("button", { name: "Delete account" }));
		await expect(args.deletion.onDelete).toHaveBeenCalledOnce();
	},
});

/**
 * Deleting from the keyboard. The confirmation keeps the reader's focus while the deletion runs: the
 * action is pending, not disabled.
 */
export const DeleteByKeyboard = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(deleting, setDeleting) => (
				<DangerZoneSection
					{...args}
					deletion={{
						...args.deletion,
						deleting,
						onDelete: () => {
							args.deletion.onDelete();
							setDeleting(true);
						},
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Delete account" }).focus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("alertdialog", { name: "Delete your account?" });
		// The dialog opens on its safe choice; the phrase comes before it.
		await waitFor(async () =>
			expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveFocus(),
		);
		await userEvent.tab({ shift: true });
		await expect(within(dialog).getByLabelText("Confirmation phrase")).toHaveFocus();
		await userEvent.keyboard("delete my account");
		await userEvent.tab();
		await userEvent.tab();
		const confirm = within(dialog).getByRole("button", { name: "Delete account" });
		await expect(confirm).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.deletion.onDelete).toHaveBeenCalledOnce();
		// Chrome moves focus off a button that turned disabled a frame later, so the check waits for it.
		await nextFrame();
		await nextFrame();
		await expect(within(dialog).getByRole("button", { name: "Deleting…" })).toHaveFocus();
	},
});

/** Pending, not disabled: the button stays focusable and starts nothing. */
export const Deleting = meta.story({
	args: {
		deletion: {
			available: true,
			deleting: true,
			solelyOwned: { status: "ready", items: [] },
			onDelete: fn(),
			confirmation: noSignInAsked,
		},
	},
	play: async ({ canvas }) => {
		const deleting = canvas.getByRole("button", { name: "Deleting…" });
		await expect(deleting).toHaveAttribute("aria-disabled", "true");
		deleting.focus();
		await expect(deleting).toHaveFocus();
	},
});

/** The signed-in account is not known yet, so the server could not confirm whose account to delete. */
export const DeletionUnavailable = meta.story({
	args: {
		deletion: {
			available: false,
			deleting: false,
			solelyOwned: { status: "ready", items: [] },
			onDelete: fn(),
			confirmation: noSignInAsked,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete account" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByLabelText("Confirmation phrase"));
		await userEvent.paste("delete my account");
		await expect(dialog.getByRole("button", { name: "Delete account" })).toBeDisabled();
	},
});

/** The server asked for a recent sign-in before it deletes the account. */
export const AsksForARecentSignIn = meta.story({
	args: {
		deletion: {
			available: true,
			deleting: false,
			solelyOwned: { status: "ready", items: [] },
			onDelete: fn(),
			confirmation: { ...noSignInAsked, open: true, maxAgeSeconds: 300 },
		},
	},
	play: async () => {
		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await expectSettledVisible(
			within(dialog).getByRole("button", { name: "Continue with GitHub" }),
		);
	},
});

/** An instance admin delivered the records of the reader's access request. Only the reader downloads them. */
export const DeliveredRecords = meta.story({
	args: { dataExport: exportIn("idle", false, deliveredRecords) },
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByRole("heading", { name: "Records for your access request" }),
		).toBeVisible();
		await expect(canvas.getByText(/prepared these records for your request/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Download records" }));
		await expect(args.dataExport.onDownloadDelivered).toHaveBeenCalledWith(
			"11111111-1111-1111-1111-111111111111",
		);
	},
});

export const DownloadingDeliveredRecords = meta.story({
	args: {
		dataExport: exportIn("idle", false, deliveredRecords, "11111111-1111-1111-1111-111111111111"),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Download records" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Checking for delivered records shows nothing: most readers have none. */
export const DeliveredRecordsLoading = meta.story({
	args: { dataExport: exportIn("idle", false, { status: "loading" }) },
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("heading", { name: "Records for your access request" }),
		).toBeNull();
	},
});

const retryDeliveries = fn();

export const DeliveredRecordsError = meta.story({
	args: { dataExport: exportIn("idle", false, { status: "error", onRetry: retryDeliveries }) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("could not check");
		await userEvent.click(canvas.getByRole("button", { name: "Try again" }));
		await expect(retryDeliveries).toHaveBeenCalledOnce();
	},
});
