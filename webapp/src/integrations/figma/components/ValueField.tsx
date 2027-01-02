import { cn } from "cn";
import { SymbolIcon, type SymbolName } from "@/integrations/figma/foundations/glyphs";
import i from "@/integrations/figma/examples/Inspector.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

interface ValueProps {
	label: string;
	value: string;
	icon?: SymbolName;
	prefix?: string;
	menu?: boolean;
	state?: "rest" | "hover" | "focus" | "pressed" | "selected" | "bound" | "disabled" | "missing";
}
/** A value in a read-only inspector. The chevron records a menu in the editor. */
export function ValueField({
	label,
	value,
	icon,
	prefix,
	menu = false,
	state = "rest",
}: ValueProps) {
	return (
		<span className={cn(s.root, i.value)} data-state={state}>
			<span className="sr-only">
				{label}
				{state !== "rest" && `, ${state}`}{" "}
			</span>
			{icon && <SymbolIcon name={icon} size={14} />}
			{prefix !== undefined && <span className={s.muted}>{prefix}</span>}
			<bdi>{value}</bdi>
			{state === "bound" && <SymbolIcon name="variable" size={14} />}
			{state === "missing" && <SymbolIcon name="alert" size={14} />}
			{menu && (
				<span className={i.end}>
					<SymbolIcon name="down" size={12} />
				</span>
			)}
		</span>
	);
}
