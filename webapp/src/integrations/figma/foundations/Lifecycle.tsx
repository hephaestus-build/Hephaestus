import { cn } from "cn";
import { SelectionBounds } from "@/integrations/figma/components/SelectionBounds";
import { branchStates, voteStates } from "@/integrations/figma/components/states";
import { DevStatus, FigmaPath, State, LayerRow } from "@/integrations/figma/examples/Design";
import { JamCanvas, StickyNote } from "@/integrations/figma/items/board/FigJam";
import { Examples } from "./Examples";
import { notes } from "./fixtures";
import g from "./Foundations.module.css";
import s from "./tokens.module.css";

export function Lifecycle() {
	return (
		<article className={cn(s.scheme, g.guide)}>
			<section>
				<h2>Work and state</h2>
				<p>
					A file contains pages. A page can contain sections, frames and components. Preserve the
					path when two frames have the same name.
				</p>
				<Examples>
					<div className={cn(s.panel, g.samples)}>
						<FigmaPath
							register="compact"
							parts={[
								{ icon: "design", name: "Trail maps" },
								{ icon: "page", name: "Routes" },
								{ icon: "section", name: "Offline" },
							]}
						/>
						<LayerRow layer={{ kind: "frame", name: "Copper Pass", expanded: true }} />
						<LayerRow layer={{ kind: "instance", name: "Save map", depth: 1, selected: true }} />
						<DevStatus
							handoff={{
								status: "READY_FOR_DEV",
								changed: true,
								note: "Keep the size visible when the label wraps.",
							}}
						/>
					</div>
					<div className={g.wrap}>
						<State value={branchStates.IN_REVIEW} />
						<State value={branchStates.CHANGES_SUGGESTED} />
						<State value={branchStates.APPROVED} />
					</div>
					<JamCanvas zoom="overview">
						<div className={g.wrap}>
							<FigmaPath register="compact" parts={[{ icon: "jam", name: "Trail interviews" }]} />
							<State value={voteStates.results} />
						</div>
						<SelectionBounds>
							<StickyNote note={notes[0]} />
						</SelectionBounds>
					</JamCanvas>
				</Examples>
				<p>
					Dev Mode can flag an edit after a handoff or completion. A FigJam board has its own voting
					sessions. It has no Dev Mode status.
				</p>
			</section>
		</article>
	);
}
