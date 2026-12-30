import { cn } from "cn";
import { SelectionBounds } from "@/integrations/figma/components/SelectionBounds";
import { StickyPalette } from "@/integrations/figma/components/StickyPalette";
import { BoardTools, ZoomControls } from "./BoardTools";
import { JamCanvas, StickyNote, type Sticky } from "./FigJam";
import { NoteTools } from "./NoteTools";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function StickySelection({
	note,
	zoom,
	palette = false,
}: {
	note: Sticky;
	zoom?: "overview" | "detail";
	palette?: boolean;
}) {
	return (
		<JamCanvas zoom={zoom}>
			<div className={cn(s.root, s.center)}>
				{palette && <StickyPalette selected={note.paper} />}
				<NoteTools note={note} />
				<SelectionBounds>
					<StickyNote note={note} />
				</SelectionBounds>
				<BoardTools active="pointer" />
				<ZoomControls />
			</div>
		</JamCanvas>
	);
}
