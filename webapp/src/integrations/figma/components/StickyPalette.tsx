import { cn } from "cn";
import type { Paper } from "@/integrations/figma/items/board/FigJam";
import p from "@/integrations/figma/examples/Workshop.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";
import j from "@/integrations/figma/items/board/FigJam.module.css";

export const papers = [
	"white",
	"gray",
	"red",
	"orange",
	"yellow",
	"green",
	"teal",
	"blue",
	"violet",
	"pink",
] satisfies Paper[];
/** The palette is part of the selection. It records the active fill. */
export function StickyPalette({ selected }: { selected: Paper }) {
	return (
		<ul className={cn(s.root, p.palette)} aria-label="Sticky note colors">
			{papers.map((paper) => (
				<li className={j.paper} data-paper={paper} data-current={paper === selected} key={paper}>
					<span className="sr-only">
						{paper}
						{selected === paper && ", selected"}
					</span>
				</li>
			))}
		</ul>
	);
}
