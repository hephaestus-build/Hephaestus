import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemGroup } from "@/components/ui/item";
import {
	Timeline,
	TimelineTime,
	TimelineItem,
	TimelineTitle,
	TimelineConnector,
	TimelineMarker,
} from "@/components/ui/timeline";
import { refKey } from "@/domain/items/item-reference";
import {
	rows,
	merge,
	issue,
	pull,
	seminar,
	notes,
	thread,
	board,
} from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ItemReference, ItemScope } from "./ItemReference";
import type { VisibleRef } from "./ladder";
import { sentence } from "./phrasing";
import { Sentence } from "./sentence";
import { sam } from "./token-fixtures";

function List({ items }: { items: readonly VisibleRef[] }) {
	return (
		<ItemScope items={items}>
			<ItemGroup render={<ul className="divide-y" />} className="mx-auto max-w-3xl gap-0">
				{items.map((work) => (
					<li className="py-2" key={refKey(work)}>
						<ItemReference to={work} level="rich" />
					</li>
				))}
			</ItemGroup>
		</ItemScope>
	);
}

const meta = preview.meta({
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Follow the same work across services. Keep the source on the path line and the state beside the title.",
			},
		},
	},
	render: () => <List items={rows} />,
});

export const MixedList = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(10);
		canvas.getByRole("link", { name: /Keep the route .*!18 .*code.example.org .*Merge request/u });
		canvas.getByRole("link", {
			name: /Let guests save a route .*!18 .*research.example.org .*Merge request/u,
		});
	},
});

const history = [
	{ work: thread, verb: { code: "START", name: "started" }, time: "09:02" },
	{ work: issue, verb: { code: "OPEN", name: "opened" }, time: "09:35" },
	{ work: merge, verb: { code: "APPROVE", name: "approved" }, time: "11:16" },
	{ work: pull, verb: { code: "MERGE", name: "merged" }, time: "12:01" },
];
export const MixedTimeline = meta.story({
	render: () => (
		<Timeline aria-label="Activity" className="mx-auto max-w-2xl">
			{history.map(({ work, verb, time }, index) => {
				const target = { ...work, state: undefined };
				const actor = { ...sam, origin: work.origin };
				return (
					<TimelineItem
						key={time}
						value={time}
						status={index === history.length - 1 ? "current" : "complete"}
					>
						<TimelineMarker variant="icon">
							<ItemReference to={target} level="mark" interactive={false} />
						</TimelineMarker>
						<TimelineConnector />
						<TimelineTitle>
							<Sentence parts={sentence(actor, verb.name, target)} />
						</TimelineTitle>
						<TimelineTime dateTime={time}>{time}</TimelineTime>
					</TimelineItem>
				);
			})}
		</Timeline>
	),
});
export const Seminar = meta.story({ render: () => <List items={seminar} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const Dark = meta.story({ globals: { theme: "dark" } });
export const DarkPhone = meta.story({
	globals: { theme: "dark", viewport: { value: "phone390" } },
});

/** A workspace with a collection, a channel and a board. Each tool supplies its own kinds. */
export const Fieldwork = meta.story({
	render: () => <List items={[notes, thread, board]} />,
	play: async ({ canvas }) => {
		canvas.getByText("Outline");
		canvas.getByText("Slack");
		canvas.getByText("Figma");
		await expect(canvas.queryByText(/pull request|merge request|code changes/iu)).toBeNull();
	},
});
