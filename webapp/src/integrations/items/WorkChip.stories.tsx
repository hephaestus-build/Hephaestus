import preview from "#.storybook/preview";
import { grammar, merge, categories } from "@/stories/integrations/examples";
import { SourceLabel } from "./SourceLabel";
import { WorkChip } from "./WorkChip";

const meta = preview.meta({
	component: WorkChip,
	parameters: { layout: "padded" },
	args: { kind: grammar.kind({ provider: merge.origin.provider, kind: merge.kind }) },
});
export const Default = meta.story();
export const FromTheCatalog = meta.story({
	render: () => (
		<div className="grid gap-3">
			{categories.map((kind) => (
				<div
					key={`${kind.option?.provider ?? "unknown"}-${kind.key}`}
					className="flex flex-wrap items-center gap-2"
				>
					<SourceLabel source={grammar.source({ provider: kind.option?.provider })} />
					<WorkChip kind={kind} />
				</div>
			))}
		</div>
	),
});
export const Unknown = meta.story({ args: { kind: grammar.kind({ kind: "future.item" }) } });
