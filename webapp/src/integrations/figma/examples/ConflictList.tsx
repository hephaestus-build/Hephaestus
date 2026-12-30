import { cn } from "cn";
import { Choice, type VersionChoice } from "@/integrations/figma/components/Choice";
import { Counter } from "@/integrations/figma/components/Counter";
import { LayerRow, type Layer } from "./Design";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Conflict {
	layer: Layer;
	choice?: VersionChoice;
}
export function ConflictList({ conflicts }: { conflicts: readonly Conflict[] }) {
	return (
		<div className={cn(s.root, s.stack, s.panel)}>
			<strong className={s.inline}>
				Resolve conflicts <Counter value={conflicts.length} />
			</strong>
			{conflicts.map(({ layer, choice }) => (
				<div key={layer.name} className={s.split}>
					<LayerRow layer={layer} />
					<Choice choice={choice} />
				</div>
			))}
		</div>
	);
}
