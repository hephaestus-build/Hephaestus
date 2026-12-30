import { Suspense } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { adapter } from "@/integrations/figma/artwork";
import { itemPageParts, itemPageReview } from "@/stories/integrations/item-page-parts";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { boardDetail, boardWork } from "./work-example";
import { WorkPage } from "./WorkPage";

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
		...itemPageParts,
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
	tags: ["page"],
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
			"#section:12:20",
		);
		// The header already names who submitted the board.
		await expect(side.queryByText("Submitted by")).toBeNull();
		await expect(canvas.getByRole("list", { name: "What riders told us" })).toBeVisible();
	},
});

export const WideDrawer = meta.story({
	args: {
		level: 3,
		density: "level",
		review: itemPageReview(
			{ reference, level: 3 },
			"Name the next step",
			"Who will check the reopening date with the operator?",
		),
	},
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas }) => {
		const side = await canvas.findByRole("complementary");
		const content = side.previousElementSibling;
		const review = canvas
			.getByRole("region", { name: "Hephaestus review" })
			.getBoundingClientRect();
		await expect(review.left).toBe(side.getBoundingClientRect().left);
		await expect(review.bottom).toBeLessThan(side.getBoundingClientRect().top);
		await expect(side.getBoundingClientRect().left).toBeGreaterThan(
			content?.getBoundingClientRect().right ?? Infinity,
		);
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
	render: (args) => {
		const detail = adapter.workDetail(boardWork);
		return (
			<Suspense>
				<div className="grid gap-4">
					{detail?.renderPart("section:12:20", args)}
					{detail?.renderPart("sticky:12:9", args)}
					{detail?.renderPart("sticky:12:5", args) ?? <p>No such sticky note</p>}
					{detail?.renderPart("section:0:0", args) ?? <p>No such section</p>}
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
