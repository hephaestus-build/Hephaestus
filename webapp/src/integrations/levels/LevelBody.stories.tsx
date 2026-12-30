import type { ReactNode } from "react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { VisibleReference } from "@/api/types.gen";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Button } from "@/components/ui/button";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refKey } from "@/integrations/items/ladder";
import { openPull } from "@/integrations/items/token-examples";
import { withPageBehind } from "@/stories/decorators";
import { board, issue, merge, notes, thread } from "@/stories/integrations/examples";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";

import { LevelBlock, LevelBody, LevelSection } from "./LevelBody";
import { LevelEmpty, LevelError, LevelLoading } from "./LevelStates";

const noop = () => undefined;

/** One level over a page, with the body that a story gives. */
function PlaceLevelExample({ children }: { children: ReactNode }) {
	return (
		<InLevelStack
			entry={{ kind: "place", id: "github:tidewater-project/tidewater" }}
			path={{ behind: [{ label: "Work", depth: 0 }], onClose: noop }}
		>
			{(level) => (
				<>
					<LevelHeader
						{...level}
						current="Repository"
						title="tidewater"
						description="Repository in tidewater-project · 12 people · 9 open"
					/>
					{children}
				</>
			)}
		</InLevelStack>
	);
}

const TITLES = [
	"Save offline routes",
	"Cache the elevation profile and the contour tiles of saved routes so that the map still draws after the device has been offline for one week",
	"Fix `RoutePlanner.nextStop()` for circular routes",
	"🚑 Ferry timetable import stops on an empty row",
	"Fahrplan-Import: Umlaute in Haltestellennamen gehen verloren",
	"Retry tile downloads on reconnect",
];

/** One row for each tool, in each tool's own state and number. */
const WORK_ROWS: VisibleReference[] = [openPull, issue, merge, thread, notes, board];

/** `count` rows with titles of very different length, for a level that holds a long list. */
function manyWorkRows(count: number): VisibleReference[] {
	return Array.from({ length: count }, (_, row) => {
		const base = WORK_ROWS[row % WORK_ROWS.length] ?? openPull;
		return {
			...base,
			id: `row-${row}`,
			title: TITLES[row % TITLES.length],
			nativeLabel: base.nativeLabel === undefined ? undefined : `#${231 - row}`,
		};
	});
}

function WorkRows({ items }: { items: readonly VisibleReference[] }) {
	return (
		<ItemScope items={items}>
			<ul className="divide-y border-y text-sm">
				{items.map((item) => (
					<li key={refKey(item)} className="py-2">
						<ItemReference to={item} level="rich" interactive={false} />
					</li>
				))}
			</ul>
		</ItemScope>
	);
}

const onOpenChange = fn();

const firstScreen = (
	<>
		<LevelBlock
			title="Review requested"
			count={3}
			action={
				<Button variant="outline" size="sm">
					Copy link
				</Button>
			}
		>
			<WorkRows items={WORK_ROWS.slice(0, 3)} />
		</LevelBlock>
		<LevelBlock title="Open work" count={6}>
			<WorkRows items={WORK_ROWS} />
		</LevelBlock>
		<LevelSection title="Merged this week" count={14} onOpenChange={onOpenChange}>
			<WorkRows items={manyWorkRows(14)} />
		</LevelSection>
		<LevelSection title="Closed issues" count={6}>
			<WorkRows items={manyWorkRows(6)} />
		</LevelSection>
		<LevelSection title="Releases" count={2}>
			<WorkRows items={manyWorkRows(2)} />
		</LevelSection>
	</>
);

const meta = preview.meta({
	component: LevelBody,
	subcomponents: { LevelBlock, LevelSection },
	tags: ["drawer-level"],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: { children: firstScreen },
	argTypes: { children: { control: false } },
	render: (args) => (
		<PlaceLevelExample>
			<LevelBody {...args} />
		</PlaceLevelExample>
	),
});

/** Two open blocks, then the rest as closed lines with their counts. */
export const Default = meta.story({
	play: async () => {
		const level = within(await settledDrawerPanel());
		await expect(level.getByRole("heading", { name: "Review requested 3" })).toBeVisible();
		await expect(level.getByRole("button", { name: "Merged this week 14" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});

/** A closed line opens in place and tells the caller, which loads its rows then. */
export const SectionOpens = meta.story({
	play: async ({ userEvent }) => {
		const level = within(await settledDrawerPanel());
		const section = level.getByRole("button", { name: "Merged this week 14" });
		const lists = level.getAllByRole("list").length;
		await userEvent.click(section);
		await expect(section).toHaveAttribute("aria-expanded", "true");
		await expect(onOpenChange).toHaveBeenCalledWith(true, expect.anything());
		await expect(level.getAllByRole("list")).toHaveLength(lists + 1);
	},
});

/** The rows of an open section are on their way: as many placeholders as its count, at most six. */
export const SectionLoading = meta.story({
	args: {
		children: (
			<>
				<LevelBlock title="Open work" count={6}>
					<WorkRows items={WORK_ROWS} />
				</LevelBlock>
				<LevelSection title="Merged this week" count={14} defaultOpen loading>
					{null}
				</LevelSection>
				<LevelSection title="Releases" count={2}>
					<WorkRows items={manyWorkRows(2)} />
				</LevelSection>
			</>
		),
	},
	play: async () => {
		const level = await settledDrawerPanel();
		await waitFor(async () =>
			expect(within(level).getByRole("status")).toHaveTextContent("Loading merged this week…"),
		);
		await expect(level.querySelectorAll('[data-slot="skeleton"]')).toHaveLength(6);
	},
});

export const Empty = meta.story({
	args: {
		children: (
			<LevelEmpty
				title="No work here this week"
				description="Work appears here after somebody opens, reviews or merges something in api."
			/>
		),
	},
});

export const Loading = meta.story({
	args: { children: <LevelLoading label="Loading api…" /> },
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		children: (
			<LevelError what="the work in api" error={{ status: 503 }} pending={false} onRetry={fn()} />
		),
	},
});

/** Forty rows and long titles: the header stays, only the body scrolls. */
export const LongContent = meta.story({
	args: {
		children: (
			<>
				<LevelBlock title="Open work" count={40}>
					<WorkRows items={manyWorkRows(40)} />
				</LevelBlock>
				<LevelSection title="Merged this week" count={1284}>
					<WorkRows items={manyWorkRows(6)} />
				</LevelSection>
			</>
		),
	},
	play: async () => {
		const level = await settledDrawerPanel();
		await expectNoPanelOverflow(level);
		await expect(
			within(level).getByRole("button", { name: "Merged this week 1,284" }),
		).toBeVisible();
	},
});

export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	parameters: { chromatic: { viewports: [390] } },
	play: async () => {
		const level = await settledDrawerPanel();
		await expectNoPanelOverflow(level);
		await expect(within(level).getByRole("button", { name: "Close" })).toBeVisible();
	},
});
