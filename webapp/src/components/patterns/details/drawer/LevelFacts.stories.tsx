import { CircleDotIcon, HistoryIcon, UsersRoundIcon } from "lucide-react";
import { expect } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { InlineLink } from "@/components/ui/inline-link";

import { LevelFacts } from "./LevelFacts";

const meta = preview.meta({
	component: LevelFacts,
	parameters: { docs: isolatedDocs },
	args: {
		facts: [
			{ label: "People", icon: UsersRoundIcon, value: "6 people" },
			{ label: "Open work", icon: CircleDotIcon, value: "37 open" },
			{ label: "Last activity", icon: HistoryIcon, value: "14 minutes ago" },
		],
	},
	argTypes: { facts: { control: false } },
	// The facts read the width of the header that holds them, so the story gives them one.
	decorators: [
		(Story) => (
			<div className="@container w-2xl max-w-full">
				<Story />
			</div>
		),
	],
});

/** A wide header: one line. Each label stays as the name of its value and as a hint. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const terms = canvas.getAllByRole("term");
		await expect(terms.map((term) => term.textContent)).toEqual([
			"People",
			"Open work",
			"Last activity",
		]);
		const [first, second] = canvas.getAllByRole("definition");
		// One line: the second fact starts beside the first, not under it.
		await expect(second?.getBoundingClientRect().top).toBe(first?.getBoundingClientRect().top);
		await expect(canvas.getByText("6 people").closest("[data-agent-hidden]")).toBeNull();
	},
});

/** A record without one of its facts leaves no gap and no dot. */
export const OneMissing = meta.story({
	args: {
		facts: [
			{ label: "People", icon: UsersRoundIcon, value: "6 people" },
			undefined,
			{ label: "Last activity", icon: HistoryIcon, value: "14 minutes ago" },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("definition")).toHaveLength(2);
	},
});

/** Facts about a person or their work are not for the page tools. A value can be a link. */
export const Personal = meta.story({
	args: {
		personal: true,
		facts: [
			{
				label: "Work",
				value: (
					<InlineLink tone="muted" href="#work">
						Show station groups on the map view #775
					</InlineLink>
				),
			},
			{ label: "Recorded", icon: HistoryIcon, value: "2 minutes ago" },
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /^Show station groups/u }).closest("[data-agent-hidden]"),
		).not.toBeNull();
	},
});

/** Values that do not fit on the line wrap to the next one, and no line starts with a dot. */
export const LongValues = meta.story({
	args: {
		facts: [
			{ label: "Count", value: "12,480 merge requests" },
			{
				label: "In",
				value: "course/ws26/teams/team-05-pier-planner/imports/tide-gauge-readings-of-the-north",
			},
			{ label: "Period", value: "1 January to 29 December" },
		],
	},
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getAllByRole("definition")).toHaveLength(3);
		await expect(canvasElement.scrollWidth).toBeLessThanOrEqual(canvasElement.clientWidth);
	},
});

/** A narrow header: each fact takes a line, with its label in front. */
export const Narrow = meta.story({
	decorators: [
		(Story) => (
			<div className="@container w-80 max-w-full">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByRole("definition");
		await expect(canvas.getByText("People")).toBeVisible();
		await expect(second?.getBoundingClientRect().top).toBeGreaterThan(
			first?.getBoundingClientRect().bottom ?? Infinity,
		);
	},
});

/** With no fact at all, nothing is rendered: no empty list for a screen reader. */
export const NoFacts = meta.story({
	args: { facts: [] },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.queryByRole("term")).toBeNull();
		await expect(canvasElement.querySelector("dl")).toBeNull();
	},
});
