import { cn } from "cn";
import { StickyPalette } from "@/integrations/figma/components/StickyPalette";
import g from "./Foundations.module.css";
import s from "./tokens.module.css";

const roles = [
	["paper", "Panel", "FFFFFF", "2C2C2C"],
	["well", "Input", "F5F5F5", "383838"],
	["line", "Separator", "E6E6E6", "474747"],
	["ink", "Text", "1E1E1E", "FFFFFF"],
	["secondary", "Secondary text", "626262", "BDBDBD"],
	["selection", "Selected layer", "E5F4FF", "304B65"],
	["action", "Bounds", "0D99FF", "0D99FF"],
	["component", "Instance bounds", "9747FF", "9747FF"],
	["positive", "Ready for dev", "14AE5C", "14AE5C"],
	["warning", "Changed", "FFCD29", "FFCD29"],
	["complete", "Completed", "C4C4C4", "C4C4C4"],
	["negative", "Error", "F24822", "F24822"],
] as const;
export function Colors() {
	return (
		<article className={cn(s.scheme, g.guide)}>
			<section>
				<h2>Color roles</h2>
				<p>
					Blue identifies a frame selection. Purple identifies a component or instance. The editor
					changes with the theme. Paper keeps its fill.
				</p>
				<div className={g.roles}>
					{roles.map(([role, label, light, dark]) => (
						<div key={role} className={g.role}>
							<strong>{label}</strong>
							{(["light", "dark"] as const).map((mode) => (
								<span key={mode} className={mode}>
									<span className={cn(s.root, g.color)}>
										<i style={{ "--swatch": `var(--${role})` }} />
										<span className="sr-only">{mode}</span>
										<code>{mode === "light" ? light : dark}</code>
									</span>
								</span>
							))}
						</div>
					))}
				</div>
				<h3>FigJam paper</h3>
				<StickyPalette selected="yellow" />
				<p>
					Sticky notes and shapes have separate palettes. A yellow note uses <code>FFE299</code>. A
					light yellow shape uses <code>FFECBD</code> with a <code>FFC943</code> edge.
				</p>
				<p>
					Dark surfaces and the grays used for small text are estimates. Darker foregrounds keep
					small labels legible against light panels.
				</p>
			</section>
		</article>
	);
}
