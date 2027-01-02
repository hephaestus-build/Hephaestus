import { cn } from "cn";
import i from "@/integrations/figma/examples/Inspector.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export const swatches = {
	forest: "133E36",
	mint: "D0EBCD",
	sand: "FFF9EB",
	night: "132F30",
	sea: "40524C",
} as const;
export type Swatch = keyof typeof swatches;
/** The color and the value are always paired. */
export function ColorChip({ color, opacity = 100 }: { color: Swatch; opacity?: number }) {
	return (
		<span className={cn(s.root, i.value)}>
			<i className={i.chip} data-color={color} />
			<bdi dir="ltr">{swatches[color]}</bdi>
			<span className={i.end}>{opacity}%</span>
		</span>
	);
}
