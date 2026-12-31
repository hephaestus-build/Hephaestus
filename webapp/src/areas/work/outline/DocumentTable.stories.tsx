import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { documents } from "@/stories/outline-documents";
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

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** At 320 CSS pixels each document is a block, and no fact is lost. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your first day")).toBeVisible();
		await expectNoPageOverflow();
	},
});
