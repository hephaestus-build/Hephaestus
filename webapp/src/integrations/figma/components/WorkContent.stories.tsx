import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { FigJamNode, FigJamNoteNode } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { boardPage } from "./work-fixtures";
import { WorkContent } from "./WorkContent";

const { board } = boardPage;

const plan: FigJamNode = {
	kind: "SECTION",
	id: "s1",
	name: "Test a change to the filters",
	bounds: { x: -200, y: 100, width: 860, height: 360 },
};
const fixed: FigJamNoteNode = {
	kind: "NOTE",
	form: "sticky",
	id: "b",
	parentId: plan.id,
	authorName: "Eli West",
	text: "Keep the scale fixed.",
	color: "#FFE299",
	bounds: { x: -160, y: 210, width: 210, height: 210 },
};
const keyboard: FigJamNoteNode = {
	...fixed,
	id: "c",
	authorName: "Lin Shah",
	text: "Try the same filter with the keyboard.",
	color: "#233642",
	bounds: { x: 90, y: 210, width: 210, height: 210 },
};
const legend: FigJamNoteNode = {
	kind: "NOTE",
	form: "shape",
	id: "d",
	parentId: plan.id,
	text: "Check the legend",
	bounds: { x: 380, y: 240, width: 240, height: 100 },
};

const meta = preview.meta({
	component: WorkContent,
	render: (args) => (
		<div className={args.level === 3 ? "mx-auto max-w-xl" : "mx-auto max-w-3xl"}>
			<WorkContent {...args} />
		</div>
	),
	args: { level: 2, board },
});

/** Each note stands where it is on the board, with its own words and its writer. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const heard = within(canvas.getByRole("list", { name: "What riders told us" }));
		await expect(heard.getAllByRole("listitem")).toHaveLength(6);
		const gate = heard.getByText("I walked to the stop and the gate was locked.");
		const open = heard.getByText("The map still showed the stop as open.");
		const reopen = heard.getByText("Tell me when it opens again.");
		// The second note is beside the first. The fourth is below it.
		await expect(open.getBoundingClientRect().left).toBeGreaterThan(
			gate.getBoundingClientRect().right,
		);
		await expect(reopen.getBoundingClientRect().top).toBeGreaterThan(
			gate.getBoundingClientRect().bottom,
		);
		await expect(heard.getAllByText("Eli West")).toHaveLength(2);
		await expect(
			canvas.getByText("Test with three riders on Thursday").closest('[data-kind="other"]'),
		).not.toBeNull();
		await expect(canvas.queryByText(/no position/u)).toBeNull();
	},
});

export const Drawer = meta.story({ args: { level: 3 }, globals: { theme: "dark" } });

/** What lies in no section follows the sections, without a name of its own. */
export const OutsideSections = meta.story({
	args: {
		board: {
			...board,
			nodes: [
				{ kind: "NOTE", form: "sticky", id: "l1", text: "<strong>Release</strong>" },
				{ kind: "NOTE", form: "sticky", id: "l2", text: "Try again" },
				{ kind: "NOTE", form: "sticky", id: "l3", text: "Try again" },
				{ kind: "SECTION", id: "q", name: "Open questions" },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("<strong>Release</strong>")).toBeVisible();
		await expect(canvas.getAllByText("Try again")).toHaveLength(2);
		await expect(canvas.getByRole("list")).not.toHaveAccessibleName();
		await expect(canvas.getByText("Open questions")).toAppearBefore(
			canvas.getByText("<strong>Release</strong>"),
		);
	},
});

/** The plugin found no words. */
export const NoWords = meta.story({
	args: { board: { ...board, nodes: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This submission has no words.")).toBeVisible();
	},
});

/** Connectors name what they connect. A section inside another one stays inside it. */
export const ConnectorsAndNestedSections = meta.story({
	args: {
		board: {
			...board,
			nodes: [
				plan,
				fixed,
				keyboard,
				{ kind: "SECTION", id: "s2", parentId: plan.id, name: "After the release" },
				{ ...legend, parentId: "s2" },
				{
					kind: "CONNECTOR",
					id: "k1",
					parentId: plan.id,
					text: "then",
					from: { kind: "ELEMENT", elementId: fixed.id },
					to: { kind: "ELEMENT", elementId: legend.id },
				},
				{
					kind: "CONNECTOR",
					id: "k2",
					parentId: plan.id,
					text: "",
					from: { kind: "ELEMENT", elementId: keyboard.id },
					to: { kind: "OUTSIDE" },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		const connectors = within(canvas.getByRole("list", { name: "Connectors" }));
		await expect(
			connectors.getByText("Keep the scale fixed. → Check the legend: then"),
		).toBeVisible();
		await expect(connectors.getByText(/→ an item that was not sent$/u)).toBeVisible();
		await expect(canvas.getByText("After the release")).toBeVisible();
	},
});

/** A table keeps its rows and columns, and the notes that lie on its cells. */
export const TableWithNotes = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		board: {
			...board,
			nodes: [
				plan,
				{
					kind: "TABLE",
					id: "t",
					parentId: plan.id,
					rows: 2,
					columns: 2,
					headerRow: true,
					headerColumn: false,
					cells: [
						{ id: "t1", row: 0, column: 0, text: "Stop" },
						{ id: "t2", row: 0, column: 1, text: "Opens again" },
						{ id: "t3", row: 1, column: 0, text: "Larch Pass" },
					],
				},
				{ ...fixed, cellId: "t3", text: "Ask the operator." },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Opens again" })).toBeVisible();
		await expect(canvas.getByRole("cell", { name: /Larch Pass/u })).toContainElement(
			canvas.getByText("Ask the operator."),
		);
		canvas.getByRole("cell", { name: "Not sent" });
		await expectNoPageOverflow();
	},
});

/** A phone keeps the layout. The section scrolls inside its frame, and the keyboard can reach it. */
export const BoardPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		const layout = canvas.getByRole("group", { name: "Layout of What riders told us" });
		await expect(layout).toHaveAttribute("tabindex", "0");
		await expect(layout.scrollWidth).toBeGreaterThan(layout.clientWidth);
		await expect(canvas.getByText("Tell me when it opens again.")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A long note makes its section larger. Its words stay inside its own paper. */
export const LongNote = meta.story({
	args: {
		board: {
			...board,
			nodes: [
				plan,
				{
					...fixed,
					text: "Keep the scale fixed for the dates that the reader picked. When a series is hidden, leave every tick mark where it is, and say in the legend which series is hidden. A reader who compares two weeks must see the same axis in both, or a quiet week looks as busy as the release week.",
				},
				keyboard,
				legend,
			],
		},
	},
	play: async ({ canvas }) => {
		const note = canvas.getByText(/A reader who compares two weeks/u);
		const paper = note.closest("li");
		await expect(note.getBoundingClientRect().bottom).toBeLessThanOrEqual(
			paper?.getBoundingClientRect().bottom ?? 0,
		);
	},
});

/** Notes without a usable position follow the board, and the page says so. */
export const PartialPositions = meta.story({
	args: {
		board: {
			...board,
			nodes: [
				plan,
				fixed,
				keyboard,
				legend,
				{
					...fixed,
					id: "e",
					text: "Try another browser.",
					color: "red",
					bounds: { x: 0, y: 0, width: 0, height: 10 },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The board gave no position for these notes.")).toBeVisible();
		await expect(canvas.getByText("Try another browser.").closest("li")).not.toHaveStyle({
			position: "absolute",
		});
		await expect(canvas.getByText("Keep the scale fixed.").closest("li")).toHaveStyle({
			position: "absolute",
		});
	},
});

/** One box without its section says nothing about where the note is. */
export const OnePositionedNote = meta.story({
	args: { board: { ...board, nodes: [{ ...fixed, parentId: undefined }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Keep the scale fixed.").closest("li")).not.toHaveStyle({
			position: "absolute",
		});
		await expect(canvas.getByText("Eli West")).toBeVisible();
		await expect(canvas.queryByRole("group")).toBeNull();
	},
});
