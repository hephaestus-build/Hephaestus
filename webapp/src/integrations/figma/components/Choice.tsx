import { cn } from "cn";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import s from "@/integrations/figma/foundations/tokens.module.css";

export type VersionChoice = "Main" | "Branch";
export function Choice({ choice }: { choice?: VersionChoice }) {
	return (
		<span className={cn(s.root, s.choice)} data-choice={choice}>
			<SymbolIcon name={choice === undefined ? "alert" : "check"} size={14} />
			{choice ?? "Unresolved"}
		</span>
	);
}
