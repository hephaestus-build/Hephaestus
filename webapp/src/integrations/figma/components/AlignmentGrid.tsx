import { cn } from "cn";
import i from "@/integrations/figma/examples/Inspector.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export const alignments = [
	"top left",
	"top center",
	"top right",
	"middle left",
	"center",
	"middle right",
	"bottom left",
	"bottom center",
	"bottom right",
] as const;
export type Alignment = (typeof alignments)[number];
export function AlignmentGrid({ position }: { position: Alignment }) {
	return (
		<span className={cn(s.root, i.alignment)} role="img" aria-label={`Align ${position}`}>
			{alignments.map((point) => (
				<i key={point} data-position={point} data-current={point === position} />
			))}
		</span>
	);
}
