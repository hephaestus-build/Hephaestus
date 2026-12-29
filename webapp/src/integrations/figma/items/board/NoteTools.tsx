import { cn } from "cn";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import type { Sticky } from "./FigJam";
import j from "./FigJam.module.css";
import p from "@/integrations/figma/examples/Workshop.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function NoteTools({ note }: { note: Sticky }) {
	return (
		<div className={cn(s.root, p.context)}>
			<b className={j.paper} data-paper={note.paper}>
				<span className="sr-only">{note.paper}</span>
			</b>
			<span>
				Aa
				<SymbolIcon name="down" />
			</span>
			<span>
				Small
				<SymbolIcon name="down" />
			</span>
			<i aria-hidden />
			{(["bold", "strike", "link", "list", "author"] as const).map((icon) => {
				const active =
					(icon === "bold" && note.bold === true) ||
					(icon === "strike" && note.strike === true) ||
					(icon === "author" && note.author !== undefined);
				return (
					<span key={icon} data-active={active}>
						<SymbolIcon name={icon} size={20} />
						<span className="sr-only">
							{icon}
							{active && ", selected"}
						</span>
					</span>
				);
			})}
			<i aria-hidden />
			<span>
				<SymbolIcon name="agent" />
				Ask agent
			</span>
		</div>
	);
}
