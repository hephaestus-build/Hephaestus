import { cn } from "cn";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import s from "./Colors.module.css";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

const roles = [
	["paper", "Message surface", "#FFFFFF", "#1A1D21"],
	["ink", "Message text", "#1D1C1D", "#D1D2D3"],
	["meta", "Timestamp", "#616061", "#ABABAD"],
	["blue", "Mentions and links", "#1264A3", "#65C3ED"],
	["reply-ink", "Replies", "#1264A3", "#3FA7C9"],
	["green", "Active and complete", "#007A5A", "#5DD6A7"],
	["red", "Unread and errors", "#B9184A", "#FF8BB3"],
	["edge", "Divider", "#DEDEDE", "#404346"],
	["thread-wash", "Selected thread", "#FFFBE3", "#301E00"],
	["hover", "Hovered message", "#F2F2F2", "#292A2E"],
	["pill", "Reaction", "#F1F1F1", "#292A2E"],
	["counter", "Unread count", "#BE1240", "#E78BAB"],
	["plum", "Current tab", "#611F69", "#EBA6EF"],
] as const;
function Colors() {
	return (
		<div className={d.page}>
			<p>
				Light and dark values appear in that order. The surface and body colors match published
				examples. Other colors are estimates. We darken the compact time and blue name for contrast.
			</p>
			<ul className={d.grid}>
				{roles.map(([role, label, light, dark]) => (
					<li className={d.item} key={role}>
						<div className={d.pair}>
							{["light", "dark"].map((theme) => (
								<div className={theme} key={theme}>
									<div className={cn(s.surface, d.swatch)} data-tone={role} />
								</div>
							))}
						</div>
						<div className={d.text}>
							<b>{label}</b>
							<p>
								{light} · {dark}
							</p>
						</div>
					</li>
				))}
			</ul>
			<InlineLink href={sources.dark} external tone="prose">
				Slack desktop dark mode
			</InlineLink>
		</div>
	);
}
const meta = preview.meta({
	component: Colors,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Slack uses separate colors for conversation text, links, reactions and unread activity.",
			},
		},
	},
});
export const Default = meta.story();
