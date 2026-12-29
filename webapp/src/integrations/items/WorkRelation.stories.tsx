import preview from "#.storybook/preview";
import { related, feedback, merge, issue } from "@/stories/integrations/examples";
import { refKey } from "./ladder";
import { partLabel } from "./relations";
import { WorkRelation } from "./WorkRelation";

const meta = preview.meta({
	component: WorkRelation,
	parameters: { layout: "padded" },
	args: { relation: { type: "closes", from: merge, to: issue } },
});
export const InASentence = meta.story({
	render: ({ relation }) => (
		<p>
			<WorkRelation relation={relation} />.
		</p>
	),
});
export const AcrossSources = meta.story({
	render: () => (
		<ol className="grid gap-3 text-sm">
			{[...related, ...feedback].map((relation) => (
				<li key={relation.type === "feedback" ? partLabel(relation.to) : refKey(relation.from)}>
					<WorkRelation relation={relation} />
				</li>
			))}
		</ol>
	),
});
