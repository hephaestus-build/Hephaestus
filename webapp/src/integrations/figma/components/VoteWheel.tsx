import { cn } from "cn";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { BoardTools } from "@/integrations/figma/items/board/BoardTools";
import { Avatar, type Participant } from "@/integrations/figma/items/board/Collaboration";
import { formatNumber } from "@/lib/numbers";
import { VoteStamp } from "./VoteStamp";
import v from "./Vote.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function VoteWheel({ remaining, voter }: { remaining: number; voter?: Participant }) {
	return (
		<BoardTools
			active="stamp"
			vote={
				<span className={cn(s.root, v.wheel)}>
					<span className={v.ring} aria-hidden>
						{(["up", "plus", "star", "question", "down", "flame"] as const).map((icon) => (
							<VoteStamp key={icon} kind={icon} size={19} />
						))}
						{voter ? <Avatar person={voter} /> : <span className={v.dot} />}
						<VoteStamp kind="heart" size={19} />
						<SymbolIcon name="stamp" />
					</span>
					<strong>
						{remaining === 0 ? (
							"I’m done"
						) : (
							<>
								{formatNumber(remaining)} {remaining === 1 ? "vote" : "votes"} left
							</>
						)}
					</strong>
				</span>
			}
		/>
	);
}
