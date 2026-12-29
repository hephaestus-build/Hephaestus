import { ColorPalette } from "@/integrations/outline/components/ColorPalette";
import { Surface } from "@/integrations/outline/components/Surface";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { Example, Guide } from "./Guide";
import { parts } from "./parts";
import { sources } from "./sources";
import styles from "./Catalogue.module.css";

const roles = [
	["paper", "Page", "#ffffff", "#111319"],
	["text", "Text", "#111319", "#e6e6e6"],
	["secondary", "Secondary", "#394351", "#bac5d3"],
	["mute", "Caption", "#536279", "#a1aec2"],
	["link", "Link", "#0366d6", "#6bafff"],
	["accent", "Action", "#0366d6", "#0366d6"],
	["mark", "Highlight", "#fcde94", "#503d01"],
	["line", "Input border", "#dae1e9", "#394351"],
	["divider", "Divider", "#dae1e9", "#262a37"],
	["menu", "Menu", "#ffffff", "#181c25"],
	["sidebar", "Sidebar", "hsl(212 31% 95%)", "#08090c"],
	["code", "Code", "#f4f7fa", "#1d202a"],
	["star", "Star", "#edba07", "#f5be31"],
] as const;

export function Colors() {
	return (
		<Guide
			readings={[
				["Theme", sources.theme],
				["Editor colors", parts.Highlight.source],
			]}
		>
			<p>
				Each pair uses Outline’s page background. This library increases contrast for secondary
				text, small captions, primary badges and links in dark mode. The light and dark caption
				colors give contrast ratios of 6.19 and 8.27 against their pages.
			</p>
			<ReviewFrame id={parts.Surface.id} label="Page, text, controls and navigation">
				{(theme) => (
					<Surface register="native">
						<div className={styles.roles}>
							{roles.map(([role, name, light, dark]) => (
								<div key={role}>
									<span aria-hidden style={{ "--sample-color": `var(--ol-${role})` }} />
									<span>{name}</span>
									<code>{theme === "light" ? light : dark}</code>
								</div>
							))}
						</div>
					</Surface>
				)}
			</ReviewFrame>
			<h3>Editor colors</h3>
			<p>
				The editor has eight colors. Each has a separate value for text, highlighted text and table
				cells. The yellow mark uses #fcde94 on white and #503d01 on charcoal.
			</p>
			<Example part="ColorPalette" label="Text, highlights and table cells">
				<ColorPalette />
			</Example>
		</Guide>
	);
}
