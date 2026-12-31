import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { documentCollection, documentDetail, documentOrigin } from "./work-fixtures";
import { DocumentFacts } from "./WorkContent";

const meta = preview.meta({
	component: DocumentFacts,
	args: { origin: documentOrigin, place: documentCollection, detail: documentDetail },
	render: (args) => (
		<div className="max-w-64">
			<DocumentFacts {...args} />
		</div>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const facts = within(canvas.getByLabelText("Document details"));
		await expect(facts.getByText("🧭")).toBeVisible();
		await expect(facts.getByRole("link", { name: /Field guides/u })).toHaveAttribute(
			"href",
			documentCollection.url,
		);
		await expect(facts.getAllByText("Lena Ortiz")).toHaveLength(2);
		await expect(facts.getByText("6 days ago")).toHaveAttribute(
			"datetime",
			documentDetail.publishedAt?.toISOString(),
		);
		await expect(facts.getByText("1 day ago")).toBeVisible();
		await expect(facts.getByText("4 · 1 resolved thread")).toBeVisible();
		await expect(facts.queryByText("Revision shown")).toBeNull();
	},
});

/** The page header names the newest revision. An earlier one is named here. */
export const EarlierRevision = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: { revision: "5d2b1c9a-7e43-4a8e-b0f6-91c3d2e4a7b2" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Revision shown").nextElementSibling?.querySelector("time"),
		).toHaveAttribute("datetime", documentDetail.revisions[1]?.createdAt.toISOString());
		await expect(canvas.queryByText("5d2b1c9a-7e43-4a8e-b0f6-91c3d2e4a7b2")).toBeNull();
		await expectNoPageOverflow();
	},
});

/** A collection that the reader cannot see gives no name, icon or link. */
export const UnavailableCollection = meta.story({
	args: { place: { availability: "UNAVAILABLE" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Collection")).toBeNull();
		await expect(canvas.queryByText("🧭")).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.getByText("Author")).toBeVisible();
	},
});

export const RemovedAuthor = meta.story({
	args: {
		place: undefined,
		detail: {
			comments: [],
			revisions: [],
			history: [],
			publishedAt: documentDetail.publishedAt,
			author: documentDetail.author && { ...documentDetail.author, availability: "REMOVED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Lena Ortiz")).toBeNull();
		await expect(canvas.queryByText("Author")).toBeNull();
		await expect(canvas.getByRole("time")).toBeVisible();
	},
});

export const Nothing = meta.story({
	args: {
		place: undefined,
		detail: { comments: [], revisions: [], history: [], text: "Only the text." },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Document details")).toBeNull();
	},
});
