import { cn } from "cn";
import {
	Assistant,
	Forward,
	Message,
	More,
	Reaction,
	Todo,
} from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import m from "./message.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

const choices = [
	["Add reaction…", Reaction],
	["Reply to thread", Message],
	["Forward message…", Forward],
	["Add to-do", Todo],
	["Ask Slackbot", Assistant],
	["More actions", More],
] as const;
export function MessageActions({ system = false }: { system?: boolean }) {
	return (
		<div
			className={cn(s.root, s.surface, m.tools)}
			role="img"
			aria-label={(system ? [choices[0], choices[4], choices[5]] : choices)
				.map(([title]) => title)
				.join(", ")}
		>
			{choices.map(([title, Glyph], index) =>
				system && index > 0 && index < 4 ? null : (
					<span key={title}>
						<Glyph size={icon.standard} />
					</span>
				),
			)}
		</div>
	);
}
