import { ArrowRightIcon } from "lucide-react";

import type { StandingCounts } from "@/areas/reviews/vocabulary/standing-counts";
import { StandingSummaryBox } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { countsTogether } from "@/components/practice-vocabulary/feedback-text";
import { ALL_PRACTICE_GROUPS_LEVEL } from "@/components/practice-vocabulary/practice-profile-address";
import { InlineLink } from "@/components/ui/inline-link";

export interface PracticeStandingSummaryProps {
	/** How many practices sit at each standing; the ring and the legend are drawn from these. */
	counts: StandingCounts;
	/**
	 * Every workspace practice has a standing, reviewed or not, so zero here is a workspace with no
	 * practices.
	 */
	practiceCount: number;
	groupCount: number;
	loading?: boolean;
}

/** What the ring and its counts mean, beside them. The registry's sentence for each standing stays on its badge. */
const STANDING_INFO = (
	<InfoTip
		label="About your standing"
		// Over the summary's link, which covers the whole box for a pointer.
		className="relative z-10"
		lead="Reviews of your recent work determine your standing for each practice. It is not a grade."
	>
		<InfoLines
			lines={[
				{
					term: "The ring",
					text: "counts your practices by standing. Gray means no standing yet.",
				},
				{
					term: "A practice",
					text: "describes how your team works. A practice group brings related practices together.",
				},
			]}
		/>
	</InfoTip>
);

export function PracticeStandingSummary({
	counts,
	practiceCount,
	groupCount,
	loading = false,
}: PracticeStandingSummaryProps) {
	return (
		// One link names the destination and covers the card with a pseudo-element, so the whole
		// card is the pointer path while the words stay the keyboard path. The words turn to the
		// accent while the card is hovered, as every inline link on the practice surfaces does on
		// its own hover.
		<div>
			<StandingSummaryBox
				layout="fill"
				label={
					practiceCount === 0 ? "No practices set up yet" : countLabel(practiceCount, groupCount)
				}
				counts={counts}
				loading={loading}
				info={STANDING_INFO}
				className="group/panel group/link relative transition-colors duration-150 focus-within:bg-accent/50 hover:bg-accent/50 motion-reduce:transition-none"
			>
				<InlineLink
					render={<DetailStackLink entry={ALL_PRACTICE_GROUPS_LEVEL} />}
					tone="action"
					size="sm"
					className="w-full whitespace-nowrap after:absolute after:inset-0 sm:w-auto sm:shrink-0 sm:self-center"
				>
					See all practice groups
					<ArrowRightIcon
						className="size-3.5 shrink-0 transition-transform duration-150 ease-enter motion-safe:group-hover/panel:translate-x-0.5 motion-reduce:transition-none rtl:rotate-180 rtl:motion-safe:group-hover/panel:-translate-x-0.5"
						aria-hidden
					/>
				</InlineLink>
			</StandingSummaryBox>
		</div>
	);
}

/** "16 practices in 5 groups": one clause, so both counts are digits as soon as either is. */
function countLabel(practiceCount: number, groupCount: number): string {
	return countsTogether([
		{ n: practiceCount, one: "practice", many: "practices" },
		{ n: groupCount, one: "group", many: "groups" },
	]).join(" in ");
}
