import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { expectFocusRing, expectSolidFocusLine } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LineTabsLink, LineTabsRail, LineTabsSkeleton, LineTabCount } from "./LineTabsRail";

const TABS = [
	{ value: "newest", label: "Newest", count: 2 },
	{ value: "open", label: "Open", count: 6 },
	{ value: "resolved", label: "Resolved", count: 3 },
	{ value: "all", label: "All", count: 9 },
];

const meta = preview.meta({
	component: LineTabsRail,
	subcomponents: { LineTabCount, LineTabsLink, LineTabsSkeleton },
	parameters: { layout: "padded" },
	render: (args) => (
		<Tabs defaultValue="newest" className="gap-4">
			<LineTabsRail {...args}>
				<TabsList variant="line" aria-label="Feedback">
					{TABS.map((tab) => (
						<TabsTrigger key={tab.value} value={tab.value}>
							{tab.label}
							<LineTabCount count={tab.count} />
						</TabsTrigger>
					))}
				</TabsList>
				<span className="pb-2 text-sm text-muted-foreground">Newest first</span>
			</LineTabsRail>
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
	play: async ({ canvas, userEvent }) => {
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
	globals: { viewport: { value: "reflow" } },
	render: () => <LineTabsSkeleton tabs={4} />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("tab")).toBeNull();
		await expectNoPageOverflow();
	},
});

/** The last tab wraps in a narrow drawer. End moves focus and the marker to that row. */
export const MobileReflow = meta.story({
	args: { className: "max-w-64" },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await document.fonts.ready;
		await userEvent.tab();
		await userEvent.keyboard("{End}");
		const last = canvas.getByRole("tab", { name: "All 9", selected: true });
		const first = canvas.getByRole("tab", { name: "Newest 2" });
		await expectFocusRing(last);
		await expect(last.getBoundingClientRect().top).toBeGreaterThan(
			first.getBoundingClientRect().bottom,
		);
		await waitFor(async () => {
			const marker = canvas.getByRole("tablist").querySelector("[data-slot=tabs-indicator]");
			const bottom = marker?.getBoundingClientRect().bottom ?? -1;
			await expect(Math.abs(bottom - last.getBoundingClientRect().bottom)).toBeLessThan(1);
		});
		await expectNoPageOverflow();
	},
});
