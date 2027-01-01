import { cn } from "cn";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import i from "@/integrations/figma/examples/Inspector.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export const flows = ["vertical", "horizontal", "wrap", "grid"] as const;
export type Flow = (typeof flows)[number];
export function Direction({ flow }: { flow: Flow }) {
	return (
		<span className={cn(s.root, i.direction)} role="img" aria-label={`Flow, ${flow}`}>
			{flows.map((name) => (
				<span key={name} data-active={flow === name}>
					<SymbolIcon name={name} size={14} />
				</span>
			))}
		</span>
	);
}
