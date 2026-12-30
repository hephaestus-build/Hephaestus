import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { renderDialog } from "@/stories/DialogExample";
import { exampleReference } from "@/stories/integrations/test-data";

import type { OutlineCollection } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { pending } from "@/test/async";

import { RemoveCollectionAlertDialog } from "./RemoveCollectionAlertDialog";

const collection: OutlineCollection = {
	id: "1",
	collectionId: "3f9a2c10-8b4e-4d2a-9c1f-2b6d5e4a7c88",
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "docs.collection",
		id: "3f9a2c10-8b4e-4d2a-9c1f-2b6d5e4a7c88",
		title: "Engineering Handbook",
	}),
	urlId: null,
	color: null,
	icon: null,
	description: null,
	documentCount: 42,
	documentsUpstream: 42,
	exportsSkippedForBudget: null,
	state: "ENABLED",
	syncStatus: "COMPLETE",
	lastSyncedAt: new Date("2026-06-01T00:10:00Z"),
	lastSyncError: null,
	createdAt: new Date("2026-06-01T00:00:00Z"),
};

/**
 * Destructive confirmation for un-mirroring an Outline collection. The copy states the real
 * consequence — every mirrored document is erased from Hephaestus — while making clear the source
 * documents in Outline are untouched. Because the corpus is re-syncable there is no type-to-confirm
 * gate (unlike the Slack twin); a rejected mutation keeps the dialog open to retry.
 *
 * The alert dialog is portalled, so the plays query the document rather than the story canvas.
 */
const meta = preview.meta({
	component: RemoveCollectionAlertDialog,
	render: renderDialog(RemoveCollectionAlertDialog),
	parameters: { docs: isolatedDocs, layout: "centered" },
	args: {
		collection,
		open: true,
		onOpenChange: fn(),
		onConfirm: fn(),
		removedFocusId: "mirrored-collections-heading",
	},
});

/** Many mirrored documents — the copy pluralises and states the exact count that will be erased. */
export const Open = meta.story({
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/all 42 mirrored documents/iu);
		dialog.getByText(/erases the feedback on them and each answer that used them/iu);

		await userEvent.click(dialog.getByRole("button", { name: /remove and erase/iu }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ collectionId: collection.collectionId });
	},
});

/** Exactly one document — the copy switches to the singular "its 1 mirrored document". */
export const SingleDoc = meta.story({
	args: { collection: { ...collection, documentCount: 1 } },
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/its 1 mirrored document/iu);
	},
});

/** Deleted in Outline — there is nothing to mirror again, and its documents are cleared already. */
export const DeletedInOutline = meta.story({
	args: { collection: { ...collection, state: "DELETED", documentCount: 0 } },
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/you cannot mirror it again/iu);
		await expect(dialog.queryByText(/mirrored documents/iu)).not.toBeInTheDocument();
	},
});

/** A rejected removal keeps the dialog open so the admin can retry. */
export const Rejected = meta.story({
	args: {
		onConfirm: fn(async () => {
			throw new Error("outline rejected the removal");
		}),
	},
	play: async () => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: /remove and erase/iu }));
		await expectSettledVisible(await screen.findByRole("alertdialog"));
	},
});

/**
 * A removal in flight owns the dialog until its answer. Escape does not close it, so a later answer
 * cannot close a confirmation that was opened after this one.
 */
export const Removing = meta.story({
	args: { onConfirm: fn(async (): Promise<void> => pending()) },
	play: async ({ args }) => {
		const dialog = within(await screen.findByRole("alertdialog"));
		await userEvent.click(dialog.getByRole("button", { name: /remove and erase/iu }));
		// Pending, not disabled: the action keeps the focus of the reader who pressed it.
		await expect(dialog.getByRole("button", { name: "Removing…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(dialog.getByRole("button", { name: "Cancel" })).toBeDisabled();

		await userEvent.keyboard("{Escape}");
		await expectSettledVisible(await screen.findByRole("alertdialog"));
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** Closed — nothing is rendered until the row's Remove opens it. */
export const Closed = meta.story({
	args: { open: false },
	play: async () => {
		await expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
	},
});
