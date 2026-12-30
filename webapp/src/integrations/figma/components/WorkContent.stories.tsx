import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { FigJamSection } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";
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

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Mina Park/u })).toHaveAttribute(
			"href",
			submittedBy.url,
		);
		await expect(canvas.getByText("Mina Park").closest("[data-agent-hidden]")).not.toBeNull();
		await expect(canvas.getByRole("time")).toHaveAttribute("datetime", submittedAt.toISOString());
		const notes = canvas.getByRole("list", { name: "What to try next" });
		await expect(notes.closest("[data-agent-hidden]")).not.toBeNull();
		await expect(within(notes).getAllByRole("listitem")).toHaveLength(3);
		await expect(notes.querySelector("[data-paper]")).toBeNull();
		await expect(notes).not.toHaveTextContent("I lost my place");
	},
});

export const Drawer = meta.story({ args: { level: 3 }, globals: { theme: "dark" } });

export const SubmissionOnly = meta.story({
	args: {
		detail: { submittedAt, submittedBy: { ...submittedBy, availability: "REMOVED" }, sections: [] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Mina Park")).toBeNull();
		await expect(canvas.getByRole("time")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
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
	args: { detail: { sections: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		detail: {
			submittedBy: { ...submittedBy, title: undefined, nativeLabel: "mina.park" },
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
		await expect(canvas.getByText("mina.park")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Board = meta.story({
	args: { detail: { submittedBy, submittedAt, sections: [plan] } },
	play: async ({ canvas }) => {
		const layout = canvas.getByRole("img", { name: "Board layout by item number" });
		const boxes = layout.querySelectorAll("rect");
		await expect(boxes).toHaveLength(4);
		await expect(boxes[1]).toHaveAttribute("x", "-160");
		await expect(boxes[1]).toHaveAttribute("y", "210");
		await expect(boxes[1]).toHaveAttribute("fill", "#FFE299");
		const entries = within(canvas.getByRole("list", { name: plan.title }));
		await expect(entries.getAllByRole("listitem")).toHaveLength(4);
		await expect(entries.getByText("Eli West")).toBeVisible();
		await expect(entries.getByText("Keep the scale fixed.")).toBeVisible();
		await expect(
			entries.getByText("Check the legend").closest('[data-kind="shape"]'),
		).not.toBeNull();
	},
});

export const BoardPhone = meta.story({
	args: { detail: { submittedBy, submittedAt, sections: [plan] } },
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Lin Shah")).toBeVisible();
		await expect(canvas.getByText("Try the same filter with the keyboard.")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const PartialSubmission = meta.story({
	args: {
		detail: {
			sections: [
				{
					notes: ["Test twice", "Test twice", "Check the legend"],
					elements: [
						{
							id: "1",
							kind: "sticky",
							text: "Test twice",
							color: "red",
							bounds: { x: 0, y: 0, width: 0, height: 10 },
						},
						{
							id: "2",
							kind: "text",
							text: "Try another browser.",
							bounds: { x: 0, y: 1, height: 5 },
						},
						{
							id: "3",
							kind: "sticky",
							text: "Check the legend",
							bounds: { x: 1, y: 2, width: 10, height: 10 },
						},
					],
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Test twice")).toHaveLength(2);
		await expect(canvas.getByText("Check the legend")).toBeVisible();
		await expect(canvas.getByText("Try another browser.")).toBeVisible();
		await expect(canvas.queryByRole("img", { name: "Board layout by item number" })).toBeNull();
	},
});

export const OnePositionedNote = meta.story({
	args: { detail: { sections: [{ ...plan, notes: [], elements: plan.elements.slice(1, 2) }] } },
	play: async ({ canvas }) => {
		const box = canvas
			.getByRole("img", { name: "Board layout by item number" })
			.querySelector("rect");
		await expect(box).toHaveAttribute("x", "-160");
		await expect(box).toHaveAttribute("fill", "#FFE299");
		await expect(canvas.getByText("Eli West")).toBeVisible();
	},
});
