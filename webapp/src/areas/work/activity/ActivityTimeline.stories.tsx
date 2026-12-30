import type { ComponentProps } from "react";
import { expect, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ActivityWork } from "@/api/types.gen";
import { ItemGroup } from "@/components/ui/item";
import { ItemReference } from "@/integrations/items/ItemReference";
import { useWorkGlyph } from "@/integrations/registry";
import {
	ada,
	bob,
	chen,
	dana,
	eli,
	fay,
	gitLabUser,
	gitLabMergeRequest,
} from "@/stories/activity-story-data";
import { withStandardPage } from "@/stories/decorators";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";

import { timelineAxis } from "./activity-timeline";
import { ActivityTimeline, ActivityTimelineRow, ActivityTimelineFrame } from "./ActivityTimeline";

const stamp = (day: number, hour = 0, minute = 0) => new Date(2026, 8, day, hour, minute);
const today = stamp(27, 18);
const columns = timelineAxis({ kind: "custom", from: stamp(21), to: stamp(27) }, today, []);
const reviewer = gitLabUser(chen);
const author = gitLabUser(bob);
const commenter = gitLabUser(ada);
const request: ActivityWork = {
	id: "work:300",
	itemId: "8300",
	hasLinkedWork: false,
	occurrences: [
		{ kind: "REVIEW_APPROVED", occurredAt: stamp(24, 16), actorId: reviewer.id },
		{ kind: "REVIEW_CHANGES_REQUESTED", occurredAt: stamp(24, 15), actorId: reviewer.id },
		...Array.from({ length: 18 }, (_, index) => ({
			kind: "CODE_COMMENTED" as const,
			occurredAt: stamp(24, 14, 17 - index),
			actorId: commenter.id,
		})),
	],
	work: {
		...gitLabMergeRequest,
		createdAt: stamp(21, 9),
		updatedAt: stamp(24, 16),
		checks: undefined,
	},
	people: [author, reviewer, commenter],
	actions: [
		{ kind: "PULL_REQUEST_OPENED", count: 1 },
		{ kind: "REVIEW_APPROVED", count: 1 },
		{ kind: "REVIEW_CHANGES_REQUESTED", count: 1 },
		{ kind: "CODE_COMMENTED", count: 57 },
	],
	lastOccurredAt: stamp(24, 16),
};

function ActivityTimelineStory({
	columns: axis,
	own,
}: {
	columns: ComponentProps<typeof ActivityTimeline>["columns"];
	own: boolean;
}) {
	const item: ActivityWork = own
		? {
				...request,
				outcome: {
					reviewId: "2204bb23-7e06-415d-bc55-09fdef3beff0",
					resultIds: [
						"9114548c-5874-458a-afaf-86429f0ab101",
						"9114548c-5874-458a-afaf-86429f0ab102",
						"9114548c-5874-458a-afaf-86429f0ab103",
					],
					recordedAt: stamp(24, 17),
					counts: { MET: 2, NOT_MET: 1 },
				},
			}
		: request;
	return (
		<ActivityTimeline columns={axis}>
			<ItemGroup variant="outline" render={<ol />}>
				<ActivityTimelineRow
					workspaceSlug="atlas"
					columns={axis}
					today={today}
					subjectId={own ? author.id : undefined}
					item={item}
				/>
			</ItemGroup>
		</ActivityTimeline>
	);
}

const meta = preview.meta({
	component: ActivityTimeline,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	args: { columns, children: null },
	render: (args) => <ActivityTimelineStory columns={args.columns} own={false} />,
});

/** The member sees twenty dated events and the counts for all sixty. */
export const PartialHistory = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Latest 20 of 60 events · 40 omitted")).toBeVisible();
		const trigger = canvas.getByRole("button", { name: /Events for.*!42.*Approved.*Chen Wei/u });
		await userEvent.click(trigger);
		await expect(
			await canvas.findByText("Stripes mark dates with incomplete history."),
		).toBeVisible();
		await expect(canvas.getByRole("img", { name: "57 comments on code" })).toBeVisible();
		const history = canvas.getAllByRole("list").at(-1);
		if (!history) {
			throw new Error("Missing history");
		}
		const dated = within(history).getAllByRole("listitem");
		await expect(dated).toHaveLength(20);
		await expect(dated.at(-1)).toHaveTextContent(/Approved.*Chen Wei/u);
		await expect(canvas.queryByText(/Reviewed ·/u)).toBeNull();
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
	},
});

/** The author also received a review. Its event is separate from the provider's limit. */
export const OwnReview = meta.story({
	render: (args) => <ActivityTimelineStory columns={args.columns} own />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Events for.*!42.*Reviewed/u }));
		const result = await canvas.findByRole("link", { name: "Reviewed · 2 met, 1 not met" });
		await expect(result).toHaveAttribute(
			"href",
			expect.stringMatching(/\/w\/atlas\/practices.*2204bb23-7e06-415d-bc55-09fdef3beff0/u),
		);
		await expect(canvas.getByText("Latest 20 of 60 events · 40 omitted")).toBeVisible();
	},
});

export const YearOnPhone = meta.story({
	render: (args) => <ActivityTimelineStory columns={args.columns} own />,
	args: {
		columns: timelineAxis({ kind: "preset", preset: "1y" }, today, []),
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Events for/u }));
		await canvas.findByText("Stripes mark dates with incomplete history.");
		await expectNoPageOverflow();
	},
});

const quarter = timelineAxis({ kind: "preset", preset: "90d" }, today, []);

function TotalsStory({ personal }: { personal: boolean }) {
	const item: ActivityWork = {
		...request,
		occurrences: [],
		people: personal
			? [commenter]
			: [commenter, reviewer, author, gitLabUser(dana), gitLabUser(eli), gitLabUser(fay)],
		actions: personal ? [{ kind: "CODE_COMMENTED", count: 9 }] : request.actions,
	};
	return (
		<ActivityTimeline columns={quarter}>
			<ItemGroup variant="outline" render={<ol />}>
				<ActivityTimelineRow
					workspaceSlug="atlas"
					columns={quarter}
					today={today}
					subjectId={personal ? commenter.id : undefined}
					item={item}
				/>
			</ItemGroup>
		</ActivityTimeline>
	);
}

/** All six people receive credit. The grouped totals cannot identify who approved the merge request. */
export const WorkspaceTotals = meta.story({
	render: () => <TotalsStory personal={false} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Period totals")).toBeVisible();
		await expect(canvas.getByText(/Last activity ·/u)).toHaveTextContent(/24 September/u);
		await expect(canvas.getByText(/Each dot marks/u)).toBeVisible();
		await expect(canvas.getByText(/Credited to/u)).toHaveTextContent(/Ada Lovelace.*Chen Wei/u);
		const more = canvas.getByRole("button", { name: "4 more" });
		await userEvent.click(more);
		await expect(await screen.findByText("Fay Iyer")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expect(more).toHaveFocus();
	},
});

/** Bob wrote the merge request. These are Ada's comments in the selected period. */
export const PersonalTotals = meta.story({
	render: () => (
		<div className="max-w-80">
			<TotalsStory personal />
		</div>
	),
	globals: { theme: "dark", viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Bob Brenner")).toBeVisible();
		await expect(canvas.getByText(/Credited to/u)).toHaveTextContent(/Ada Lovelace/u);
		await expect(canvas.getByRole("img", { name: "9 comments on code" })).toBeVisible();
		await expect(canvas.getByText(/Last activity ·/u)).toHaveTextContent(/24 September/u);
		await expect(canvas.getByText(/Each dot marks/u)).toBeVisible();
		const september = canvas.getAllByText("Sep");
		await expect(september.at(-2)).not.toBeVisible();
		const last = september.at(-1);
		await expect(last).toBeVisible();
		await expect(last).toHaveStyle({ writingMode: "horizontal-tb" });
		await expectNoPageOverflow();
	},
});

const guide = exampleReference({
	provider: "OUTLINE",
	kind: "docs.document",
	id: "backup-recovery",
	title: "Recover a daily backup",
	url: "https://docs.example.com/doc/backup-recovery",
});
const editor = exampleReference({
	provider: "OUTLINE",
	kind: "person",
	id: "sara",
	title: "Sara Gomez",
});

function DocumentHistory() {
	const icon = useWorkGlyph(guide.kind, guide.origin.provider);
	const edited = stamp(25, 11);
	return (
		<ActivityTimeline columns={columns}>
			<ItemGroup variant="outline" render={<ol />}>
				<ActivityTimelineFrame
					title={<ItemReference to={guide} level="named" />}
					name="Recover a daily backup"
					columns={columns}
					today={today}
					workspaceSlug="atlas"
					lastOccurredAt={edited}
					omitted={0}
					events={[
						{ at: edited, icon, actor: { reference: editor }, label: "Edited", decisive: false },
						{ at: stamp(23, 9), icon, label: "Published", decisive: true },
					]}
				/>
			</ItemGroup>
		</ActivityTimeline>
	);
}

/** A document has no visible collection or author. Only the edit identifies a person. */
export const WithoutPlace = meta.story({
	render: () => <DocumentHistory />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("link", { name: /Recover a daily backup/u })).toBeVisible();
		const expand = canvas.getByRole("button", {
			name: /Events for Recover a daily backup.*Edited.*Sara Gomez/u,
		});
		await userEvent.click(expand);
		await expect(await canvas.findByText("Published")).toBeVisible();
		await expect(canvas.queryByText("Period totals")).toBeNull();
		await expect(canvas.queryByText("by")).toBeNull();
		await userEvent.click(expand);
		await expect(expand).toHaveAttribute("aria-expanded", "false");
	},
});
