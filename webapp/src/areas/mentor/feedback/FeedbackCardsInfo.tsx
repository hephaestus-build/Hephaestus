import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { GROUP_COLORS_NOTE } from "@/components/practice-vocabulary/group-visuals";

import { CARD_TRIGGER } from "./practice-feedback-cards";

export function FeedbackCardsInfo() {
	return (
		<InfoTip label="About feedback cards" lead={CARD_TRIGGER}>
			<InfoLines
				lines={[
					{
						term: "A card resolves",
						text: "when reviews find no repeat of the problem in several pieces of work in a row. The card shows how many more you need.",
					},
					{ term: "Feedback on one piece of work", text: "stays on that work." },
					{ term: "Group colors", text: GROUP_COLORS_NOTE },
				]}
			/>
		</InfoTip>
	);
}
