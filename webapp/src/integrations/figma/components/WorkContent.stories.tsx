import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { FigJamSection } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";
import { boardDetail } from "./work-example";
import { WorkContent } from "./WorkContent";

const submittedBy = exampleReference({
	provider: "FIGMA",
	kind: "person",
	id: "32",
	title: "Mina Park",
	url: "https://design.example.org/people/mina",
});
const submittedAt = hoursBefore(4);
const sections = [
	{
		title: "What readers noticed",
		elements: [],
		notes: [
			"The bars got taller when I hid releases. Did we ship more fixes?",
			"I lost my place when the chart redrew.",
		],
	},
	{
		title: "What to try next",
		elements: [],
		notes: [
			"Keep the scale fixed for the dates I picked.",
			"Show the count beside each series in the legend.",
			"Try the filters with a keyboard.\nDoes focus stay on the same button?",
		],
	},
];

const plan = {
	id: "s1",
	title: "Test a change to the filters",
	bounds: { x: -200, y: 100, width: 860, height: 360 },
	elements: [
		{
			id: "a",
			kind: "text",
			text: "When a series disappears",
			bounds: { x: -160, y: 130, width: 420, height: 48 },
		},
		{
			id: "b",
			kind: "sticky",
			authorName: "Eli West",
			text: "Keep the scale fixed.",
			color: "#FFE299",
			bounds: { x: -160, y: 210, width: 210, height: 210 },
		},
		{
			id: "c",
			kind: "sticky",
			authorName: "Lin Shah",
			text: "Try the same filter with the keyboard.",
			color: "#233642",
			bounds: { x: 90, y: 210, width: 210, height: 210 },
		},
		{
			id: "d",
			kind: "shape",
			text: "Check the legend",
			bounds: { x: 380, y: 240, width: 240, height: 100 },
		},
	],
	notes: [
		"When a series disappears",
		"Keep the scale fixed.",
		"Try the same filter with the keyboard.",
		"Check the legend",
	],
} satisfies FigJamSection;

const meta = preview.meta({
	component: WorkContent,
	render: (args) => (
		<div className={args.level === 3 ? "mx-auto max-w-xl" : "mx-auto max-w-3xl"}>
			<WorkContent {...args} />
		</div>
	),
	args: { level: 2, detail: { submittedBy, submittedAt, sections } },
});

/** Each note stands where it is on the board, with its own words and its writer. */
export const Complete = meta.story({
	args: { detail: boardDetail },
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
		// No numbers and no legend stand for the notes.
		await expect(canvas.queryByRole("img")).toBeNull();
		await expect(canvas.queryByText("1")).toBeNull();
		await expect(canvas.queryByText(/no position/u)).toBeNull();
	},
});

/** A submission of words alone has no positions. Its notes stand in reading order. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const notes = canvas.getByRole("list", { name: "What to try next" });
		await expect(notes.closest("[data-agent-hidden]")).not.toBeNull();
		await expect(within(notes).getAllByRole("listitem")).toHaveLength(3);
		await expect(notes.querySelector("[data-paper]")).toBeNull();
		await expect(notes).not.toHaveTextContent("I lost my place");
		await expect(canvas.queryByText("Mina Park")).toBeNull();
		await expect(canvas.queryByRole("time")).toBeNull();
	},
});

export const Drawer = meta.story({
	args: { level: 3, detail: boardDetail },
	globals: { theme: "dark" },
});

export const Untitled = meta.story({
	args: {
		detail: {
			sections: [
				{ elements: [], notes: ["<strong>Release</strong>", "Try again", "Try again"] },
				{ title: "Open questions", elements: [], notes: [] },
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("<strong>Release</strong>")).toBeVisible();
		await expect(canvas.getAllByText("Try again")).toHaveLength(2);
		await expect(canvas.getByRole("list")).not.toHaveAccessibleName();
		await expect(canvas.queryByRole("time")).toBeNull();
	},
});

export const Empty = meta.story({
	args: { detail: { submittedBy, submittedAt, sections: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		detail: {
			sections: [
				{
					title: "Filter behavior on a phone in portrait mode",
					elements: [],
					notes: [
						"Keep chart_axis_stays_fixed_when_the_release_series_is_hidden_and_restored in the test plan.",
					],
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/chart_axis_stays_fixed/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Board = meta.story({
	args: { detail: { submittedBy, submittedAt, sections: [plan] } },
	play: async ({ canvas }) => {
		const entries = within(canvas.getByRole("list", { name: plan.title }));
		await expect(entries.getAllByRole("listitem")).toHaveLength(4);
		await expect(entries.getByText("Eli West")).toBeVisible();
		const fixed = entries.getByText("Keep the scale fixed.").closest("li");
		const keyboard = entries.getByText("Try the same filter with the keyboard.").closest("li");
		await expect(fixed).toHaveStyle({ position: "absolute" });
		// The two notes keep the gap that the board gives them.
		await expect(keyboard?.getBoundingClientRect().left).toBeGreaterThan(
			fixed?.getBoundingClientRect().right ?? Infinity,
		);
		await expect(
			entries.getByText("Check the legend").closest("li")?.getBoundingClientRect().left,
		).toBeGreaterThan(keyboard?.getBoundingClientRect().right ?? Infinity);
		await expect(entries.getByText("Check the legend")).toHaveAttribute("data-kind", "shape");
	},
});

/** A phone keeps the layout. The section scrolls inside its frame, and the keyboard can reach it. */
export const BoardPhone = meta.story({
	args: { detail: boardDetail },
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
		detail: {
			sections: [
				{
					...plan,
					elements: plan.elements.map((element) =>
						element.id === "b"
							? {
									...element,
									text: "Keep the scale fixed for the dates that the reader picked. When a series is hidden, leave every tick mark where it is, and say in the legend which series is hidden. A reader who compares two weeks must see the same axis in both, or a quiet week looks as busy as the release week.",
								}
							: element,
					),
				},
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
export const PartialSubmission = meta.story({
	args: {
		detail: {
			sections: [
				{
					...plan,
					notes: [...plan.notes, "Ask two more readers."],
					elements: [
						...plan.elements,
						{
							id: "e",
							kind: "sticky",
							text: "Try another browser.",
							color: "red",
							bounds: { x: 0, y: 0, width: 0, height: 10 },
						},
					],
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The board gave no position for these notes.")).toBeVisible();
		const loose = canvas.getByText("Try another browser.").closest("li");
		await expect(loose).not.toHaveStyle({ position: "absolute" });
		await expect(canvas.getByText("Ask two more readers.")).toBeVisible();
		await expect(canvas.getByText("Keep the scale fixed.").closest("li")).toHaveStyle({
			position: "absolute",
		});
	},
});

/** One box without its section says nothing about where the note is. */
export const OnePositionedNote = meta.story({
	args: {
		detail: {
			sections: [{ notes: [], elements: plan.elements.slice(1, 2) }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Keep the scale fixed.").closest("li")).not.toHaveStyle({
			position: "absolute",
		});
		await expect(canvas.getByText("Eli West")).toBeVisible();
		await expect(canvas.queryByRole("group")).toBeNull();
	},
});
