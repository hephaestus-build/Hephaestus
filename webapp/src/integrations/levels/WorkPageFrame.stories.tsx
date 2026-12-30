import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { Button } from "@/components/ui/button";
import { SearchInput } from "@/components/ui/input-group";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkPageFrame } from "./WorkPageFrame";
import { WorkSummaryLine } from "./WorkSummaryLine";

const VIEWS = [
	{ value: "overview", label: "Overview" },
	{ value: "people", label: "People" },
	{ value: "pull-requests", label: "Pull requests" },
	{ value: "issues", label: "Issues" },
	{ value: "threads", label: "Threads" },
] as const;

/** Rows that stand for the view: the frame gives them the width and takes nothing from them. */
function Rows({ count }: { count: number }) {
	return (
		<ul className="divide-y border-y text-sm">
			{Array.from({ length: count }, (_, row) => (
				<li key={row} className="py-2.5">
					Row {row + 1} of the view
				</li>
			))}
		</ul>
	);
}

const meta = preview.meta({
	component: WorkPageFrame,
	tags: ["isolatedDocs"],
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		title: "Work",
		pages: (
			<SegmentedControl aria-label="Whose work" value="workspace" onValueChange={fn()}>
				<SegmentedControlItem value="workspace">Workspace</SegmentedControlItem>
				<SegmentedControlItem value="yours">Yours</SegmentedControlItem>
			</SegmentedControl>
		),
		actions: (
			<Button variant="outline" size="sm">
				Copy link
			</Button>
		),
		scope: (
			<Button variant="outline" size="sm">
				Everything
			</Button>
		),
		tabs: <FilterToggle label="View" options={VIEWS} value="people" onChange={fn()} />,
		search: (
			<SearchInput
				className="w-full sm:w-64"
				placeholder="Search people"
				aria-label="Search people"
				value=""
				onChange={fn()}
			/>
		),
		summary: (
			<WorkSummaryLine
				since="Since Friday, 17:40"
				parts={[
					{ key: "requests", content: "2 review requests" },
					{ key: "merged", content: "5 pull requests merged" },
				]}
			/>
		),
		children: <Rows count={8} />,
	},
	argTypes: {
		pages: { control: false },
		actions: { control: false },
		scope: { control: false },
		tabs: { control: false },
		search: { control: false },
		summary: { control: false },
		attention: { control: false },
		children: { control: false },
		levels: { control: false },
	},
});

/** Title, scope and numbers take three lines. The first row of the view starts under 180 px. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.getByText("Row 1 of the view").getBoundingClientRect().top).toBeLessThan(
			180,
		);
	},
});

/** A page with nothing to narrow has no scope line, and the view moves up. */
export const TitleOnly = meta.story({
	args: {
		pages: undefined,
		actions: undefined,
		scope: undefined,
		tabs: undefined,
		search: undefined,
		summary: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Row 1 of the view").getBoundingClientRect().top).toBeLessThan(
			120,
		);
	},
});

/** What needs the reader stands between the numbers and the view. */
export const WithAttention = meta.story({
	args: {
		attention: (
			<p className="rounded-lg border p-3 text-sm">Needs your attention: 2 review requests</p>
		),
	},
	play: async ({ canvas }) => {
		const attention = canvas.getByText(/^Needs your attention/u);
		const row = canvas.getByText("Row 1 of the view");
		await expect(attention.compareDocumentPosition(row)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
	},
});

/** A long view: the scope line stays in reach while the rows scroll under it. */
export const LongView = meta.story({
	args: { children: <Rows count={80} /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Row 80 of the view")).toBeVisible();
	},
});

export const Tablet = meta.story({
	globals: { viewport: { value: "tablet", isRotated: false } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** On a phone the view becomes a select and the numbers become chips. */
export const Phone = meta.story({
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "View" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
