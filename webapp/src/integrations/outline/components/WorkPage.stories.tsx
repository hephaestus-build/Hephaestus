import { Suspense } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { adapter } from "@/integrations/outline/artwork";
import { expectNoPageOverflow } from "@/stories/reflow";
import { documentDetail, documentWork } from "./work-example";
import { WorkPage } from "./WorkPage";

function slots(name: string) {
	return {
		review: (
			<section aria-label="Your latest review" className="rounded-lg border p-4 text-sm">
				<h2 className="font-medium">Your latest review</h2>
				<p className="text-muted-foreground">1 observation on this {name}</p>
			</section>
		),
		history: (
			<section aria-label="History" className="text-sm">
				<h2 className="font-medium">History</h2>
				<p className="text-muted-foreground">3 events</p>
			</section>
		),
		links: (
			<section aria-label="Linked work" className="text-sm">
				<h2 className="font-medium">Linked work</h2>
				<p className="text-muted-foreground">Closes #412</p>
			</section>
		),
		partLink: (anchor: string) => <a href={`#${encodeURIComponent(anchor)}`} />,
	};
}

const { reference } = documentWork.item;
const open = (
	<InlineLink href={reference.url} external tone="action" size="sm">
		Open in Outline
	</InlineLink>
);

const meta = preview.meta({
	component: WorkPage,
	parameters: { layout: "padded" },
	args: {
		...slots("document"),
		reference,
		level: 2,
		density: "page",
		asOf: documentWork.asOf,
		revision: documentWork.revision,
		open,
		detail: documentDetail,
	},
});

/** The page as the item route builds it: through the tool's own `workDetail`. */
export const Default = meta.story({
	render: (args) => <Suspense>{adapter.workDetail(documentWork, 2)?.renderItem(args)}</Suspense>,
	play: async ({ canvas }) => {
		const title = await canvas.findByRole("heading", { level: 1 });
		await expect(title).toHaveTextContent("Show a closed stop on a saved route");
		await expect(canvas.getAllByRole("heading", { level: 1 })).toHaveLength(1);
		await expect(canvas.getByRole("link", { name: /Field guides/u })).toHaveAttribute(
			"href",
			"https://notes.example.org/collection/field-guides",
		);
		const header = within(title.closest("header") ?? title);
		await expect(header.getByText("Lena Ortiz")).toBeVisible();
		await expect(header.getByText("6 days ago")).toBeVisible();
		await expect(header.getByText("1 hour ago")).toBeVisible();
		// The publication line says that the document is published. No second state repeats it.
		await expect(header.queryByText("Published")).toBeNull();
		await expect(canvas.getByRole("link", { name: /Open in Outline/u })).toBeVisible();
		const side = within(canvas.getByRole("complementary", { name: "Document details" }));
		await expect(side.getByRole("link", { name: "What the directions do" })).toHaveAttribute(
			"href",
			"#passage%3AWhat%20the%20directions%20do",
		);
		await expect(side.getByText(documentWork.revision)).toBeVisible();
		// The header already names the collection and the author.
		await expect(side.queryByText("Collection")).toBeNull();
		await expect(side.queryByText("Author")).toBeNull();
		await expect(
			await canvas.findByRole("heading", { level: 3, name: "What the rider sees" }),
		).toBeVisible();
	},
});

export const Drawer = meta.story({
	args: { level: 3, density: "level" },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Show a closed stop on a saved route" }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
		await expect(await canvas.findByText(/A closed stop is still part/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A draft in no collection, by an account that was removed. */
export const Draft = meta.story({
	args: {
		reference: {
			...reference,
			place: undefined,
			state: { code: "DRAFT", name: "Draft" },
			title:
				"What a rider sees, and what the directions do, while one stop of a saved route is closed for the winter",
		},
		revision: undefined,
		open: undefined,
		links: undefined,
		history: undefined,
		detail: {
			comments: [],
			revisions: [],
			text: "Only the first lines exist.",
			author: documentDetail.author && { ...documentDetail.author, availability: "REMOVED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Draft")).toBeVisible();
		await expect(canvas.queryByText("Lena Ortiz")).toBeNull();
		await expect(canvas.queryByText(/published/iu)).toBeNull();
		await expect(await canvas.findByText("Only the first lines exist.")).toBeVisible();
	},
});

/** One heading with the text under it, for a link to that part. An unknown heading gives nothing. */
export const OnePassage = meta.story({
	render: (args) => {
		const detail = adapter.workDetail(documentWork, 2);
		return (
			<Suspense>
				{detail?.renderPart("passage:What the directions do", args)}
				{detail?.renderPart("passage:No such heading", args) ?? <p>No such passage</p>}
			</Suspense>
		);
	},
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByRole("heading", { name: "What the directions do" }),
		).toBeVisible();
		await expect(
			await canvas.findByRole("heading", { name: "When every stop is closed" }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Check your change" })).toBeNull();
		await expect(canvas.queryByText(/A closed stop is still part/u)).toBeNull();
		await expect(canvas.getByText("No such passage")).toBeVisible();
	},
});
