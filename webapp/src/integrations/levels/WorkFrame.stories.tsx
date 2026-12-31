import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { WorkFrame } from "./WorkFrame";

/** Rows that stand for the sections: the frame gives them the width and takes nothing from them. */
function Rows({ count }: { count: number }) {
	return (
		<ul className="divide-y border-y text-sm">
			{Array.from({ length: count }, (_, row) => (
				<li key={row} className="py-2.5">
					Row {row + 1}
				</li>
			))}
		</ul>
	);
}

const meta = preview.meta({
	component: WorkFrame,
	tags: ["isolatedDocs"],
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		title: "Work",
		filters: (
			<Button variant="outline" size="sm">
				All tools
			</Button>
		),
		period: (
			<Button variant="outline" size="sm">
				Last 90 days
			</Button>
		),
		children: <Rows count={8} />,
	},
	argTypes: {
		filters: { control: false },
		period: { control: false },
		summary: { control: false },
		children: { control: false },
	},
});

/** The title and one bar with the filters and the period. The sections start under them. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Last 90 days" })).toBeVisible();
		await expect(canvas.getByText("Row 1").getBoundingClientRect().top).toBeLessThan(180);
	},
});

/** A page with nothing to narrow has no bar, and its sections move up. */
export const TitleOnly = meta.story({
	args: { filters: undefined, period: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(canvas.getByText("Row 1").getBoundingClientRect().top).toBeLessThan(120);
	},
});

/** What the numbers rest on stands in one line between the bar and the sections. */
export const WithSummary = meta.story({
	args: {
		summary: (
			<p className="text-sm text-muted-foreground">
				History since 3 March 2026 for 12 of 14 repositories.
			</p>
		),
	},
	play: async ({ canvas }) => {
		const summary = canvas.getByText(/^History since/u);
		const row = canvas.getByText("Row 1");
		await expect(summary.compareDocumentPosition(row)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
	},
});

/** A long page: the bar stays in reach while the rows scroll under it. */
export const LongPage = meta.story({
	args: { children: <Rows count={80} /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Row 80")).toBeVisible();
	},
});

/**
 * On a phone the filters and the period wrap to lines of their own, and every line starts at the
 * edge of the page. The bar scrolls away, so it leaves no room for the navigation button.
 */
export const Phone = meta.story({
	decorators: [
		(Story) => (
			<div className="[--navigation-button-inset:2.5rem]">
				<Story />
			</div>
		),
	],
	globals: { viewport: { value: "phone390", isRotated: false } },
	play: async ({ canvas }) => {
		const filter = canvas.getByRole("button", { name: "All tools" });
		await expect(filter.getBoundingClientRect().left).toBe(
			canvas.getByRole("list").getBoundingClientRect().left,
		);
		await expectNoPageOverflow();
	},
});
