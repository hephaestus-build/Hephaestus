import { cn } from "cn";
import { Emoji, type EmojiInfo } from "@/integrations/slack/components/Emoji";
import { formatNumber } from "@/lib/numbers";
import m from "./message.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ReactionInfo {
	emoji: EmojiInfo;
	count: number;
	mine?: boolean;
}

export function ReactionPill({ reaction }: { reaction: ReactionInfo }) {
	const { emoji, count, mine } = reaction;
	if (!Number.isSafeInteger(count) || count <= 0) {
		return null;
	}
	return (
		<span className={cn(s.root, m.reaction)} data-mine={mine}>
			<Emoji emoji={emoji} />
			{formatNumber(count)}
			{mine === true && <span className="sr-only"> including you</span>}
		</span>
	);
}
