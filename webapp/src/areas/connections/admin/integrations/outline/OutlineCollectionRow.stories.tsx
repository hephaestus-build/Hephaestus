import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { OutlineCollection } from "@/api/types.gen";
import { Table, TableBody } from "@/components/ui/table";
import { expectSettledVisible } from "@/stories/overlay";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { OutlineCollectionRow } from "./OutlineCollectionRow";

/**
 * One mirrored Outline collection. A `<tr>` is only valid inside a table, so every story wraps the
 * row in a minimal `Table`. Pure — pause / resume / remove are delegated upward.
 *
 * This row is the management plane only: document counts and freshness live in the shared
 * `WorkspaceSyncResourcesTable` the Outline page mounts above the collections card, so the same fact is never
 * printed twice from two independently-polled queries in two different visual languages.
 */
const meta = preview.meta({
	component: OutlineCollectionRow,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<Table>
				<TableBody>
					<Story />
				</TableBody>
			</Table>
		),
	],
	args: {
		onPause: fn(),
		onResume: fn(),
		onRemove: fn(),
	},
});

const base: OutlineCollection = {
	id: "1",
	collectionId: "col-engineering",
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "docs.collection",
		id: "col-engineering",
		title: "Engineering",
	}),
	description: null,
	urlId: "engineering-4nZ3x",
	icon: null,
	color: "#4E5C6E",
	state: "ENABLED",
	syncStatus: "COMPLETE",
	documentCount: 87,
	documentsUpstream: null,
	exportsSkippedForBudget: null,
	lastSyncError: null,
	lastSyncedAt: minutesBefore(12),
	createdAt: daysBefore(30),
};

/** Steady state — mirroring, up to date, Pause offered in the row menu. */
export const Mirroring = meta.story({
	args: { collection: base },
	play: async ({ canvas }) => {
		canvas.getByText("Mirroring");
		canvas.getByText(/up to date/iu);
		canvas.getByText("engineering-4nZ3x");
		// Freshness and document count live in the sync ledger, not this row — assert their absence.
		await expect(canvas.queryByRole("button", { name: /ago$/iu })).not.toBeInTheDocument();
		await expect(canvas.queryByText("87")).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("button", { name: /actions for engineering/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /^pause$/iu }));
	},
});

/** Paused — syncing frozen, documents kept; the menu offers Resume instead of Pause. */
export const Paused = meta.story({
	args: {
		collection: {
			...base,
			id: "2",
			collectionId: "col-handbook",
			reference: exampleReference({
				provider: "OUTLINE",
				kind: "docs.collection",
				id: "col-handbook",
				title: "Handbook",
			}),
			state: "PAUSED",
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Paused");

		await userEvent.click(canvas.getByRole("button", { name: /actions for handbook/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /resume/iu }));
		await expect(screen.queryByRole("menuitem", { name: /^pause$/iu })).not.toBeInTheDocument();
	},
});

/** Deleted in Outline: Hephaestus cleared its documents, and the only action left is to remove it. */
export const DeletedInOutline = meta.story({
	args: {
		collection: {
			...base,
			id: "6",
			collectionId: "col-onboarding",
			reference: exampleReference({
				provider: "OUTLINE",
				kind: "docs.collection",
				id: "col-onboarding",
				title: "Onboarding",
			}),
			urlId: "onboarding-2kR7s",
			state: "DELETED",
			documentCount: 0,
			lastSyncError: "Collection was deleted in Outline",
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Deleted in Outline");
		canvas.getByText("No longer synced");
		// Not a failure of the sync, so there is no error to open.
		await expect(canvas.queryByRole("button", { name: /sync error/iu })).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("button", { name: /actions for onboarding/iu }));
		await expectSettledVisible(await screen.findByRole("menuitem", { name: /remove and erase/iu }));
		await expect(screen.getAllByRole("menuitem")).toHaveLength(1);
	},
});

/** First pass still running — a PENDING collection with no clean sync yet. */
export const Syncing = meta.story({
	args: {
		collection: {
			...base,
			id: "3",
			collectionId: "col-decisions",
			reference: exampleReference({
				provider: "OUTLINE",
				kind: "docs.collection",
				id: "col-decisions",
				title: "Architecture Decisions",
			}),
			urlId: null,
			icon: "📐",
			syncStatus: "PENDING",
			documentCount: 0,
			lastSyncedAt: null,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText(/syncing…/iu);
		// No urlId ⇒ no subtitle; the raw UUID is never shown.
		await expect(canvas.queryByText(/col-decisions/u)).not.toBeInTheDocument();
		// "Never synced" is the sync ledger's reading, not this row's.
		await expect(canvas.queryByText("Never")).not.toBeInTheDocument();
	},
});

/** The last sync failed — the detail opens on click (a tooltip never opens on touch) and is selectable. */
export const SyncError = meta.story({
	args: {
		collection: {
			...base,
			id: "4",
			collectionId: "col-legacy",
			reference: exampleReference({
				provider: "OUTLINE",
				kind: "docs.collection",
				id: "col-legacy",
				title: "Legacy Wiki",
			}),
			urlId: null,
			syncStatus: "PENDING",
			documentCount: 3,
			lastSyncError: "Outline API returned 403 for collections.info — the bot user lost access.",
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /sync error for legacy wiki/iu }));
		await expectSettledVisible(await screen.findByText(/the bot user lost access/iu));
	},
});

/**
 * The last pass hit the shared export budget. The skip is a property of that pass, so it sits with the
 * pass's other outcome (the sync error) in the Sync cell rather than beside a coverage count — that
 * count is the ledger's to report.
 */
export const BudgetSkipped = meta.story({
	args: {
		collection: {
			...base,
			id: "5",
			collectionId: "col-research",
			reference: exampleReference({
				provider: "OUTLINE",
				kind: "docs.collection",
				id: "col-research",
				title: "Research Notes",
			}),
			urlId: "research-8pL4m",
			documentCount: 480,
			documentsUpstream: 512,
			exportsSkippedForBudget: 32,
			lastSyncedAt: minutesBefore(30),
		},
	},
	play: async ({ canvas }) => {
		// The coverage pair is the ledger's; the warning that qualifies it stays with the pass.
		await expect(canvas.queryByText("480")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/\/ 512/u)).not.toBeInTheDocument();

		await userEvent.click(
			canvas.getByRole("button", { name: /32 documents skipped in research notes/iu }),
		);
		await expectSettledVisible(await screen.findByText(/next sync picks up anything skipped/iu));
	},
});

export const Unavailable = meta.story({
	args: { collection: { ...base, reference: { availability: "UNAVAILABLE" } } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("engineering-4nZ3x")).toBeNull();
		await expect(canvas.queryByText(base.collectionId)).toBeNull();
	},
});
