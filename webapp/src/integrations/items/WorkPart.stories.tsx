import preview from "#.storybook/preview";
import { parts, thread, merge } from "@/stories/integrations/examples";
import { ItemReference } from "./ItemReference";
import { partLabel } from "./relations";
import { WorkPart } from "./WorkPart";

const meta = preview.meta({
	component: WorkPart,
	parameters: { layout: "padded" },
	args: { part: { work: thread, location: { type: "message", position: 4 } } },
});
export const Locations = meta.story({
	render: () => (
		<ul className="grid gap-4 text-sm">
			{parts.map((part) => (
				<li key={partLabel(part)} className="grid gap-1">
					<ItemReference to={part.work} />
					<WorkPart part={part} />
				</li>
			))}
		</ul>
	),
});
export const LineRange = meta.story({
	args: {
		part: {
			work: merge,
			location: {
				type: "file",
				citation: { path: "src/river.ts", startLine: 57, endLine: 62, side: "OLD", commit: null },
			},
		},
	},
});
