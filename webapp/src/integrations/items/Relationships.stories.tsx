import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import {
	merge,
	issue,
	thread,
	pull,
	review,
	feedback,
	related,
} from "@/stories/integrations/examples";
import { refKey } from "./ladder";
import { partLabel, type Relation } from "./relations";

import { ItemReference } from "./ItemReference";
import { WorkPart } from "./WorkPart";
import { WorkRelation, outcomeLabel } from "./WorkRelation";

import {
	Timeline,
	TimelineConnector,
	TimelineItem,
	TimelineMarker,
	TimelineTitle,
	TimelineDescription,
} from "@/components/ui/timeline";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Keep the source of each reference. A relationship has a direction and a reason. Each observation refers to a specific location.",
			},
		},
	},
});
const chain = [...related, ...feedback];
const observations = feedback.filter((edge) => edge.type === "feedback");
const keyOf = (relation: Relation) =>
	relation.type === "feedback" ? partLabel(relation.to) : refKey(relation.from);

export const InProse = meta.story({
	render: () => (
		<div className="mx-auto grid max-w-prose gap-4 text-sm leading-6">
			<p>
				<ItemReference to={thread} /> led to <ItemReference to={issue} />, which{" "}
				<ItemReference to={pull} /> and <ItemReference to={merge} /> close together.
			</p>
			<p>
				<ItemReference to={review} /> covers three locations in <ItemReference to={merge} />.
			</p>
			{observations.map((edge) => (
				<p key={keyOf(edge)}>
					<WorkPart part={edge.to} /> · {outcomeLabel(edge.outcome)}
				</p>
			))}
		</div>
	),
});

export const AsAList = meta.story({
	render: () => (
		<ol className="mx-auto max-w-3xl divide-y text-sm leading-6">
			{chain.map((edge) => (
				<li key={keyOf(edge)} className="py-2">
					<WorkRelation relation={edge} />
				</li>
			))}
		</ol>
	),
});

export const AsATimeline = meta.story({
	render: () => (
		<Timeline aria-label="How the work fits together" className="mx-auto max-w-2xl">
			{chain.map((edge) => (
				<TimelineItem value={keyOf(edge)} key={keyOf(edge)}>
					<TimelineMarker variant="icon">
						<ItemReference to={edge.from} level="mark" interactive={false} />
					</TimelineMarker>
					<TimelineConnector />
					<TimelineTitle>
						<ItemReference to={edge.from} level="named" interactive={false} />
					</TimelineTitle>
					<TimelineDescription>
						<WorkRelation relation={edge} />
					</TimelineDescription>
				</TimelineItem>
			))}
		</Timeline>
	),
});

export const FromDiscussionToIssue = meta.story({
	render: () => (
		<section className="mx-auto max-w-2xl">
			<ItemReference level="placed" to={issue} />
			<h3 className="mt-5 text-sm font-semibold">Discussion that led to this issue</h3>
			<ItemReference level="rich" to={thread} />
			<h3 className="mt-5 text-sm font-semibold">Code changes that close this issue</h3>
			<ItemReference level="rich" to={pull} />
			<ItemReference level="rich" to={merge} />
		</section>
	),
});

export const ReviewAndFeedback = meta.story({
	render: () => (
		<section className="mx-auto max-w-2xl">
			<ItemReference level="placed" to={merge} />
			<ItemReference level="rich" to={review} />
			<h3 className="mt-4 mb-2 text-sm font-semibold">Feedback at the next review</h3>
			<ul className="divide-y text-sm">
				{observations.map((edge) => (
					<li key={keyOf(edge)} className="flex flex-wrap justify-between gap-2 py-3">
						<WorkPart part={edge.to} />
						<span className="font-medium">{outcomeLabel(edge.outcome)}</span>
					</li>
				))}
			</ul>
		</section>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		canvas.getByText("No longer present");
		canvas.getByText("Updated");
		canvas.getByText("Unchanged");
		await expectNoPageOverflow();
	},
});
