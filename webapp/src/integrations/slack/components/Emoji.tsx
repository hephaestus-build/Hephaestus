import { icon } from "@/integrations/slack/foundations/metrics";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type EmojiInfo = { name: string; symbol: string } | { name: string; image: string };
export function Emoji({ emoji }: { emoji: EmojiInfo }) {
	return "symbol" in emoji ? (
		<span role="img" aria-label={emoji.name}>
			{emoji.symbol}
		</span>
	) : (
		<img
			className={s.custom}
			alt={emoji.name}
			src={emoji.image}
			width={icon.heading}
			height={icon.heading}
			referrerPolicy="no-referrer"
		/>
	);
}
