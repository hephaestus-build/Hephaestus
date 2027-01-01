import { expect, fn, waitFor } from "storybook/test";

import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { documents, longDocument, manyDocuments } from "@/stories/outline-documents";
import { DocumentTable } from "./DocumentTable";

const paging = { hasMore: false, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: DocumentTable,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", documents, total: { count: 26, query: "" }, ...paging },
		itemLink: (id) => <a href={`#item-${id}`} />,
		collectionLink: (id) => <a href={`#collection-${id}`} />,
	},
});

/** Each document with its collection, its last edit, and what waits for an answer. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("26 documents");
		await expect(canvas.getByRole("link", { name: "Field notes" })).toHaveAttribute(
			"href",
			"#collection-field-notes",
		);
	},
});

/** A direct share lets the reader open the document without disclosing its collection. */
export const DirectShare = meta.story({
	args: {
		state: {
			status: "ready",
			documents: documents.map((document) => ({
				...document,
				collectionId: undefined,
				reference: { ...document.reference, place: undefined },
			})),
			...paging,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Crossing the river")).toBeVisible();
		await expect(canvas.queryByText("Field notes")).toBeNull();
		await expect(canvas.queryByText("Handbook")).toBeNull();
	},
});

/** More documents wait for a press. */
export const MoreDocuments = meta.story({
	args: { state: { status: "ready", documents, ...paging, hasMore: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /more documents/iu }));
		await expect(paging.onLoadMore).toHaveBeenCalled();
	},
});

export const NoneInThisPeriod = meta.story({
	args: { state: { status: "ready", documents: [], ...paging } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No documents in this period")).toBeVisible();
	},
});

/** The filters ask for documents as they are now, so the page names no period. */
export const NoneNow = meta.story({
	args: { state: { status: "ready", documents: [], ...paging }, current: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No documents here")).toBeVisible();
	},
});

export const FirstSyncFailed = meta.story({
	args: {
		state: { status: "ready", documents: [], ...paging },
		firstImport: "failed",
		integrationLink: <a href="#integrations" />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The first document sync failed")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open integrations" })).toHaveAttribute(
			"href",
			"#integrations",
		);
		await expect(canvas.queryByText("No documents in this period")).toBeNull();
	},
});

export const FirstSyncUnfinished = meta.story({
	args: { state: { status: "ready", documents: [], ...paging }, firstImport: "unfinished" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/a workspace admin can check/iu)).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const StillImporting = meta.story({
	args: { state: { status: "ready", documents: [], ...paging }, importing: ["Outline"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Outline is still importing, so work can be missing."),
		).toBeVisible();
		await expect(canvas.queryByText("No documents in this period")).toBeNull();
	},
});

/** The list has work already. The line over it says that more can come. */
export const StillImportingWithWork = meta.story({
	args: { importing: ["Outline"] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Outline is still importing, so work can be missing."),
		).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Documents" })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** A list that the reader loaded three times keeps every document in one table. */
export const ManyDocuments = meta.story({
	args: {
		state: {
			status: "ready",
			documents: manyDocuments,
			total: { count: 214, query: "" },
			...paging,
			hasMore: true,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("214 documents");
		await waitFor(async () => expect(canvas.getByText("Route guide 60")).toBeVisible());
	},
});

/** Long names wrap in their own cell, and the numbers keep their place. */
export const LongTitles = meta.story({
	args: { state: { status: "ready", documents: [longDocument, ...documents], ...paging } },
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByText(/Which entrance to use at East Quay/u)).toBeVisible(),
		);
		await expectNoPageOverflow();
	},
});
export const LongTitlesOnPhone = LongTitles.extend({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});

/** At 320 CSS pixels each document is a block, and no fact is lost. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await waitFor(async () => expect(canvas.getByText("Your first day")).toBeVisible());
		await expectNoPageOverflow();
	},
});
