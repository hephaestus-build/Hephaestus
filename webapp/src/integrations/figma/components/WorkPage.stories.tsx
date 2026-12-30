import { Suspense } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { adapter } from "@/integrations/figma/artwork";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { boardDetail, boardWork } from "./work-example";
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

const { reference } = boardWork.item;
const open = (
	<InlineLink href={reference.url} external tone="action" size="sm">
		Open in FigJam
	</InlineLink>
);

const meta = preview.meta({
	component: WorkPage,
	parameters: { layout: "padded" },
	args: {
		...slots("board"),
		reference,
		level: 2,
		density: "page",
		asOf: boardWork.asOf,
		open,
		detail: boardDetail,
	},
});

/** The page as the item route builds it: through the tool's own `workDetail`. */
export const Default = meta.story({
	render: (args) => <Suspense>{adapter.workDetail(boardWork)?.renderItem(args)}</Suspense>,
	play: async ({ canvas }) => {
		const title = await canvas.findByRole("heading", { level: 1 });
		await expect(title).toHaveTextContent("Closed stops: what riders need");
		await expect(canvas.getAllByRole("heading", { level: 1 })).toHaveLength(1);
		const header = within(title.closest("header") ?? title);
		await expect(header.getByText("Mina Park")).toBeVisible();
		await expect(header.getByText("about 5 hours ago")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in FigJam/u })).toBeVisible();
		const side = within(canvas.getByRole("complementary", { name: "Board details" }));
		await expect(side.getByRole("link", { name: "What we try next" })).toHaveAttribute(
			"href",
			"#section%3A12%3A20",
		);
		// The header already names who submitted the board.
		await expect(side.queryByText("Submitted by")).toBeNull();
		await expect(canvas.getByRole("list", { name: "What riders told us" })).toBeVisible();
	},
});

export const Drawer = meta.story({
	args: { level: 3, density: "level" },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Closed stops: what riders need" }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
		await expectNoPageOverflow();
	},
});

/** A board in a project, with a long name and no account for its submission. */
export const InProject = meta.story({
	args: {
		reference: {
			...reference,
			title:
				"Closed stops, winter timetable and the reopening dates: what riders told us in five interviews",
			place: exampleReference({
				provider: "FIGMA",
				kind: "design.folder",
				id: "p-routes",
				title: "Route planning",
			}),
		},
		detail: { ...boardDetail, submittedBy: undefined },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Route planning")).toBeVisible();
		await expect(canvas.getByText("Submitted")).toBeVisible();
		await expect(canvas.queryByText("Submitted by")).toBeNull();
	},
});

/** One section, and one sticky note, for a link to that part. An unknown address gives nothing. */
export const OnePart = meta.story({
	render: () => {
		const detail = adapter.workDetail(boardWork);
		return (
			<Suspense>
				<div className="grid gap-4">
					{detail?.renderPart("section:12:20")}
					{detail?.renderPart("sticky:12:9")}
					{detail?.renderPart("sticky:12:5") ?? <p>No such sticky note</p>}
					{detail?.renderPart("section:0:0") ?? <p>No such section</p>}
				</div>
			</Suspense>
		);
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Keep the stop. Mark it closed.")).toBeVisible();
		await expect(canvas.getByText("Tell me when it opens again.")).toBeVisible();
		await expect(canvas.getAllByText("What riders told us")).toHaveLength(1);
		await expect(canvas.queryByText(/gate was locked/u)).toBeNull();
		// A text is not a sticky note.
		await expect(canvas.getByText("No such sticky note")).toBeVisible();
		await expect(canvas.getByText("No such section")).toBeVisible();
	},
});
