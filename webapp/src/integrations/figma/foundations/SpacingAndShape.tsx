import { cn } from "cn";
import { ValueField } from "@/integrations/figma/components/ValueField";
import { AutoLayout } from "@/integrations/figma/examples/AutoLayout";
import { Examples } from "./Examples";
import { autoLayout } from "./fixtures";
import g from "./Foundations.module.css";
import s from "./tokens.module.css";

const spacing = [
	["gap-xxs", 2, "Selected edge"],
	["gap-xs", 4, "Value and icon"],
	["gap-s", 6, "Layer and label"],
	["gap", 8, "Fields"],
	["gap-m", 12, "Panel inset"],
	["gap-l", 16, "Inspector inset"],
	["gap-xl", 24, "Activity groups"],
	["gap-xxl", 32, "Tool"],
	["bar", 40, "Sticky controls"],
	["toolbar", 48, "Board toolbar"],
] as const;
const corners = [
	["0", "0", "Sticky note"],
	["var(--radius-s)", "4", "Layer"],
	["var(--radius)", "6", "Field"],
	["var(--radius-m)", "8", "Panel"],
	["var(--radius-l)", "12", "Toolbar"],
	["var(--pill)", "Full", "Tally"],
] as const;
export function SpacingAndShape() {
	return (
		<article className={cn(s.scheme, g.guide)}>
			<section>
				<h2>Spacing</h2>
				<p>
					UI3 value fields are about 24 px high. The Auto layout panel uses 8 px gaps and a 16 px
					leading inset. These dimensions use the scale of the published UI3 example.
				</p>
				<div className={g.pair}>
					<div className={g.scale}>
						{spacing.map(([token, value, label]) => (
							<div key={token}>
								<code>{value} px</code>
								<i style={{ "--length": `var(--${token})` }} />
								<span>{label}</span>
							</div>
						))}
					</div>
					<div className={cn(s.root, g.stage)}>
						<AutoLayout layout={autoLayout} />
					</div>
				</div>
				<p>
					The text starts about one twelfth of the paper width from the edge. Short notes leave room
					above the author. Connector strokes and dot spacing follow the canvas scale.
				</p>
			</section>
			<section>
				<h2>Borders and radius</h2>
				<Examples>
					<div className={g.swatches}>
						{corners.map(([token, value, label]) => (
							<span key={label}>
								<i style={{ "--corner": token }} />
								<code>
									{value}
									{value !== "Full" && " px"}
								</code>
								{label}
							</span>
						))}
					</div>
					<div className={g.wrap}>
						<span className={g.rule}>1 px separator</span>
						<span className={g.focus}>2 px selection</span>
					</div>
				</Examples>
				<p>
					Selection handles stay 14 px across at each board scale. The 8 px circles mark the places
					where a connector can start.
				</p>
			</section>
			<section>
				<h2>Elevation</h2>
				<Examples>
					<div className={g.shadows}>
						<span>Canvas</span>
						<span>Layer</span>
						<span>Panel</span>
						<span>Sticky</span>
					</div>
				</Examples>
				<p>
					Layers have a thin edge. Floating panels use a short shadow and a softer one beneath it.
					The paper shadow has three layers. These shadows are estimates.
				</p>
			</section>
			<section>
				<h2>Motion</h2>
				<p>
					These are still previews. The state changes immediately, with no transition. Cursors stay
					in place and the timer stays at the captured reading.
				</p>
				<Examples>
					<div className={g.swatches}>
						{(["rest", "hover", "focus", "pressed", "selected", "disabled"] as const).map(
							(state) => (
								<span key={state}>
									<ValueField label="Width" prefix="W" value="Hug" menu state={state} />
									{state}
								</span>
							),
						)}
					</div>
				</Examples>
				<p>These fields show example states. Open the source file to change a value.</p>
			</section>
		</article>
	);
}
