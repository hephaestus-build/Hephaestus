import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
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
		notes: [
			"The bars got taller when I hid releases. Did we ship more fixes?",
			"I lost my place when the chart redrew.",
		],
	},
	{
		title: "What to try next",
		notes: [
			"Keep the scale fixed for the dates I picked.",
			"Show the count beside each series in the legend.",
			"Try the filters with a keyboard.\nDoes focus stay on the same button?",
		],
	},
];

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
				{ notes: ["<strong>Release</strong>", "Try again", "Try again"] },
				{ title: "Open questions", notes: [] },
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
