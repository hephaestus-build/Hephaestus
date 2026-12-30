import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkWorkspace } from "@/components/patterns/details/WorkLink";
import { ItemGroup } from "@/components/ui/item";
import { withStandardPage } from "@/stories/decorators";
import { board, notes, thread } from "@/stories/integrations/examples";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { timelineAxis } from "./activity-timeline";
import { ActivityTimeline } from "./ActivityTimeline";
import { SourceActivityRow, type SourceActivity } from "./SourceActivityRow";

const today = new Date(2026, 8, 27, 18);
const recent = new Date(2026, 8, 27, 15);
const earlier = new Date(2026, 8, 24, 17);
const columns = timelineAxis({ kind: "custom", from: new Date(2026, 8, 21), to: today }, today, []);
const actor = exampleReference({
	provider: thread.origin.provider,
	kind: "person",
	id: "45",
	title: "Ari Rowan",
});
const discussion = {
	reference: thread,
	itemId: "461",
	hasLinkedWork: true,
	lastOccurredAt: recent,
	omitted: 0,
	actions: [
		{ kind: "CREATED", count: 1 },
		{ kind: "REPLIED", count: 1 },
	],
	occurrences: [
		{ kind: "REPLIED", occurredAt: recent, actor },
		{ kind: "CREATED", occurredAt: earlier },
	],
} satisfies SourceActivity;

const meta = preview.meta({
	component: SourceActivityRow,
	args: { today, columns, workspaceSlug: "atlas", inPlace: false, item: discussion },
	decorators: [
		withStandardPage,
		(Story) => (
			<WorkWorkspace value="atlas">
				<Story />
			</WorkWorkspace>
		),
	],
	render: (args) => (
		<ActivityTimeline columns={args.columns}>
			<ItemGroup variant="outline" render={<ol />}>
				<SourceActivityRow {...args} />
			</ItemGroup>
		</ActivityTimeline>
	),
});

export const Discussion = meta.story({
	args: {
		item: {
			...discussion,
			author: exampleReference({
				provider: thread.origin.provider,
				kind: "person",
				id: "46",
				title: "Jo Kim",
			}),
		},
	},
	play: async ({ canvas, userEvent }) => {
		const trigger = await canvas.findByRole("button", { name: /Replied.*Ari Rowan/u });
		// The thread names who started it, in Slack's own row.
		await expect(await canvas.findByText("Active", { exact: false })).toBeVisible();
		const starters = canvas.getAllByText("Jo Kim");
		await expect(starters.some((name) => name.checkVisibility())).toBe(true);
		await userEvent.click(trigger);
		await expect(await canvas.findByText("Posted first message")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Linked work for/u })).toHaveAttribute(
			"href",
			expect.stringContaining("461"),
		);
		await expectNoPageOverflow();
	},
});
export const Document = meta.story({
	args: {
		item: {
			...discussion,
			reference: notes,
			actions: [
				{ kind: "PUBLISHED", count: 1 },
				{ kind: "REVISED", count: 1 },
			],
			hasLinkedWork: false,
			occurrences: [
				{ kind: "REVISED", occurredAt: recent },
				{ kind: "PUBLISHED", occurredAt: earlier },
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("button", { name: /Revised/u }));
		await expect(await canvas.findByText("Published")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /Linked work for/u })).toBeNull();
		await expect(canvas.queryByText("by")).toBeNull();
		await expect(
			canvas.getByRole("link", { name: /Item details for Crossing the river/u }),
		).toHaveAttribute("href", expect.stringContaining("461"));
	},
});
export const SubmittedVersion = meta.story({
	args: {
		item: {
			...discussion,
			reference: board,
			hasLinkedWork: false,
			occurrences: [{ kind: "SUBMITTED", occurredAt: recent }],
			omitted: 2,
			actions: [{ kind: "SUBMITTED", count: 3 }],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("button", { name: /Submitted/u }));
		await expect(await canvas.findByText(/Stripes mark dates/u)).toBeVisible();
		await expect(canvas.getByText("Latest 1 of 3 events")).toBeVisible();
		await expect(canvas.getByText("3 board submissions")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const ReviewedVersion = meta.story({
	args: {
		item: {
			...discussion,
			reference: board,
			hasLinkedWork: false,
			occurrences: [{ kind: "SUBMITTED", occurredAt: recent }],
			actions: [{ kind: "SUBMITTED", count: 1 }],
			outcome: {
				reviewId: "2204bb23-7e06-415d-bc55-09fdef3beff0",
				aboutYou: [],
				resultIds: ["9114548c-5874-458a-afaf-86429f0ab101"],
				recordedAt: today,
				counts: { NOT_MET: 1 },
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Your review · 1 not met/u }));
		await expect(await canvas.findByText("Submitted")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Your review · 1 not met" })).toHaveAttribute(
			"href",
			expect.stringContaining("2204bb23-7e06-415d-bc55-09fdef3beff0"),
		);
	},
});

const unnamed = exampleReference({ provider: thread.origin.provider, kind: "person", id: "U1" });

export const UnnamedParticipants = meta.story({
	args: {
		item: {
			...discussion,
			author: unnamed,
			occurrences: [
				{ kind: "REPLIED", occurredAt: recent, actor: { ...unnamed, id: "U2" } },
				{ kind: "CREATED", occurredAt: earlier, actor: unnamed },
			],
		},
	},
	play: async ({ canvas, canvasElement, userEvent }) => {
		const trigger = await canvas.findByRole("button", { name: /Replied/u });
		await userEvent.click(trigger);
		await expect(canvas.findByText("Posted first message")).resolves.toBeVisible();
		await expect(canvasElement).not.toHaveTextContent(/Person|U1|U2|\bby\b/u);
	},
});
