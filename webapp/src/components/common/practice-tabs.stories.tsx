import { expect, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { Tabs, TabsContent } from "@/components/ui/tabs";
import { expectSolidFocusLine } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	PracticeTabsList,
	PracticeTabsRail,
	PracticeTabsSkeleton,
	PracticeTabsTrigger,
} from "./practice-tabs";

const TABS = [
	{ value: "newest", label: "Newest", count: 2 },
	{ value: "open", label: "Open", count: 6 },
	{ value: "resolved", label: "Resolved", count: 3 },
	{ value: "all", label: "All", count: 9 },
];

const meta = preview.meta({
	component: PracticeTabsRail,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	// The rail is what a caller lays out; the tabs and their counts inside it are the story's.
	render: (args) => (
		<Tabs defaultValue="newest" className="gap-4">
			<PracticeTabsRail {...args}>
				<PracticeTabsList aria-label="Feedback">
					{TABS.map((tab) => (
						<PracticeTabsTrigger key={tab.value} value={tab.value} count={tab.count}>
							{tab.label}
						</PracticeTabsTrigger>
					))}
				</PracticeTabsList>
				<span className="pb-2 text-sm text-muted-foreground">Newest first</span>
			</PracticeTabsRail>
			{TABS.map((tab) => (
				<TabsContent key={tab.value} value={tab.value}>
					<p className="text-sm text-muted-foreground">
						{tab.label}: {tab.count}
					</p>
				</TabsContent>
			))}
		</Tabs>
	),
});

/**
 * The rail with counts: each tab's accessible name is its words and its count, with a space
 * between.
 */
export const WithCounts = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("tab").map((tab) => tab.textContent)).toStrictEqual([
			"Newest 2",
			"Open 6",
			"Resolved 3",
			"All 9",
		]);
		await expect(canvas.getByRole("tab", { name: "Newest 2" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const marker = canvas.getByRole("tablist").querySelector("[data-slot=tabs-indicator]");
		if (!marker) {
			throw new Error("Missing selection marker");
		}
		await expect(getComputedStyle(marker, "::after").bottom).toBe("0px");
	},
});

/** A panel with nothing to focus inside is a tab stop itself, so it has to show that it has focus. */
export const KeyboardReachesThePanel = meta.story({
	play: async ({ canvas }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("tab", { name: "Newest 2" })).toHaveFocus();
		await userEvent.tab();
		const panel = canvas.getByRole("tabpanel");
		await expect(panel).toHaveFocus();
		await expect(getComputedStyle(panel).boxShadow).not.toBe("none");
		await expectSolidFocusLine(panel);
	},
});

/** While the counts load the rail holds tab-shaped blanks, and no tab is a control yet. */
export const Skeleton = meta.story({
	render: () => <PracticeTabsSkeleton tabs={4} />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("tab")).toBeNull();
	},
});

/** At 320px the tabs wrap under the note beside them rather than widening the page. */
export const MobileReflow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
