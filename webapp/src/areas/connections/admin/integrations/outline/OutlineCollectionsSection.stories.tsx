import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { OutlineCollection } from "@/api/types.gen";
import { expectPendingKeepsFocus, standInRequest } from "@/stories/confirm-by-keyboard";
import { expectDismissed } from "@/stories/overlay";
import { Stateful } from "@/stories/stateful";
import { daysBefore, minutesBefore } from "@/stories/story-clock";

import { OutlineCollectionsSection } from "./OutlineCollectionsSection";

/**
 * Admin surface for the mirrored-collections plane of the Outline integration. Presentational:
 * the lifecycle mutations are delegated to the container, so these stories mock the callbacks
 * with `fn()`. The Add collections dialog and its candidates come in as props too.
 */
const meta = preview.meta({
	component: OutlineCollectionsSection,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready" },
		collections: [],
		onRegisterCollection: fn(),
		onUpdateCollectionState: fn(),
		onRemoveCollection: fn(),
		addOpen: false,
		onAddOpenChange: fn(),
		collectionCandidates: { status: "loading" },
	},
});

const engineering: OutlineCollection = {
	id: "1",
	collectionId: "col-engineering",
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "docs.collection",
		id: "col-engineering",
		title: "Engineering",
	}),
	urlId: "engineering-4nZ3x",
	color: "#4E5C6E",
	icon: null,
	description: null,
	state: "ENABLED",
	syncStatus: "COMPLETE",
	documentCount: 87,
	documentsUpstream: 87,
	exportsSkippedForBudget: null,
	lastSyncedAt: minutesBefore(12),
	lastSyncError: null,
	createdAt: daysBefore(30),
};

const decisions: OutlineCollection = {
	id: "2",
	collectionId: "col-decisions",
	reference: exampleReference({
		provider: "OUTLINE",
		kind: "docs.collection",
		id: "col-decisions",
		title: "Architecture Decisions",
	}),
	urlId: "adr-9kQ2p",
	icon: "📐",
	color: null,
	description: null,
	state: "ENABLED",
	syncStatus: "PENDING",
	documentCount: 14,
	documentsUpstream: null,
	exportsSkippedForBudget: null,
	lastSyncedAt: null,
	lastSyncError: null,
	createdAt: minutesBefore(5),
};

/** First run — no collections yet; the empty state offers an Add affordance. */
export const Empty = meta.story({
	args: { collections: [] },
	play: async ({ canvas }) => {
		canvas.getByText(/no collections mirrored yet/iu);
		await expect(
			canvas.getAllByRole("button", { name: /add collection/iu }).length,
		).toBeGreaterThan(1);
	},
});

/**
 * Mixed list — an up-to-date collection and one still on its first sync pass.
 *
 * The table is management-only: no Documents column and no Last-synced column, because those are the
 * shared sync ledger's above this card, where they can be judged against the connection's cadence.
 */
export const Populated = meta.story({
	args: { collections: [engineering, decisions] },
	play: async ({ canvas }) => {
		canvas.getByText("Engineering");
		canvas.getByText(/up to date/iu);
		canvas.getByText(/syncing…/iu);

		await expect(
			canvas.queryByRole("columnheader", { name: /documents/iu }),
		).not.toBeInTheDocument();
		await expect(
			canvas.queryByRole("columnheader", { name: /last synced/iu }),
		).not.toBeInTheDocument();
		await expect(canvas.queryByText("87")).not.toBeInTheDocument();
	},
});

/** Loading — skeleton rows while the collection list resolves. */
export const Loading = meta.story({
	args: { state: { status: "loading" }, collections: [] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("table", { name: "Outline collections", busy: true }),
		).toBeVisible();
	},
});

/** The collection-list query failed — the shared error alert with Retry, not the empty state. */
export const LoadError = meta.story({
	args: {
		collections: [],
		state: {
			status: "error",
			pending: false,
			error: { status: 503, title: "Service Unavailable", detail: "Outline sync is unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/no collections mirrored yet/iu)).not.toBeInTheDocument();
		canvas.getByText(/could not load the mirrored collections/iu);
		canvas.getByText(/outline sync is unavailable/iu);
		canvas.getByRole("button", { name: /^retry$/iu });
	},
});

/** The collection list was refused: it says so, offers no Retry, and lists no collection to remove. */
export const Refused = meta.story({
	args: {
		collections: [],
		state: { status: "error", pending: false, error: { status: 403 }, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		canvas.getByText("You do not have access to the mirrored collections");
		await expect(canvas.queryByRole("button", { name: /^retry$/iu })).not.toBeInTheDocument();
		await expect(canvas.queryByText(/no collections mirrored yet/iu)).not.toBeInTheDocument();
	},
});

/** A failed refresh keeps the collections last read, and their actions, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		collections: [engineering, decisions],
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("The mirrored collections may be out of date");
		canvas.getByRole("button", { name: /actions for engineering/iu });

		await expect(canvas.getByRole("button", { name: /^retry$/iu })).toBeEnabled();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		collections: [engineering, decisions],
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByRole("button", { name: /actions for engineering/iu });
	},
});

/** Remove opens from the row and names the collection, with the count it erases, as the list reads it. */
export const Remove = meta.story({
	args: { collections: [engineering, decisions] },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /actions for engineering/iu }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /remove and erase/iu }));
		const dialog = within(
			await screen.findByRole("alertdialog", {
				name: "Remove “Engineering” and erase its mirror?",
			}),
		);
		dialog.getByText(/all 87 mirrored documents/iu);

		await userEvent.click(dialog.getByRole("button", { name: /^remove and erase$/iu }));
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument());
	},
});

/**
 * Removing from the keyboard, through the row's menu. Escape closes only the confirmation and
 * returns focus to the row. A confirmed removal keeps focus on the action while it runs. Then the
 * row and its dialog leave, and focus goes to the section's heading, not to the page.
 */
export const RemoveByKeyboard = meta.story({
	args: { collections: [engineering, decisions] },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={args.collections}>
			{(collections, setCollections) => (
				<OutlineCollectionsSection
					{...args}
					collections={collections}
					onRemoveCollection={async (input) => {
						await args.onRemoveCollection(input);
						await standInRequest();
						setCollections(collections.filter((c) => c.collectionId !== input.collectionId));
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas }) => {
		const actions = canvas.getByRole("button", { name: "Actions for Engineering" });
		const openRemove = async () => {
			actions.focus();
			await userEvent.keyboard("{Enter}");
			const remove = await screen.findByRole("menuitem", { name: /remove and erase/iu });
			await userEvent.keyboard("{ArrowDown}");
			await waitFor(async () => expect(remove).toHaveFocus());
			await userEvent.keyboard("{Enter}");
			const dialog = await screen.findByRole("alertdialog", {
				name: "Remove “Engineering” and erase its mirror?",
			});
			await waitFor(async () =>
				expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveFocus(),
			);
			return dialog;
		};

		await openRemove();
		await userEvent.keyboard("{Escape}");
		await expectDismissed("alertdialog");
		await waitFor(async () => expect(actions).toHaveFocus());

		const dialog = await openRemove();
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await expect(args.onRemoveCollection).toHaveBeenCalledWith({
			collectionId: engineering.collectionId,
		});
		await expectPendingKeepsFocus(dialog, "Removing…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Mirrored collections" })).toHaveFocus(),
		);
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		await expect(canvas.queryByText("Engineering")).toBeNull();
	},
});
