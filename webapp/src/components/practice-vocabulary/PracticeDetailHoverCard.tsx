import type { ReactElement } from "react";
import { currentDefinition } from "@/lib/practice-definition";
import { useWorkOptions } from "@/lib/work-options";

import type { Practice } from "@/api/types.gen";
import { HoverCard, HoverCardContent, HoverCardTrigger } from "@/components/ui/hover-card";
import { itemKindLabel } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";

export interface PracticeDetailHoverCardProps {
	practice: Practice;
	/** The practice's own link, which stays the trigger rather than gaining a second tab stop. */
	children: ReactElement;
}

/**
 * The prose a practice carries, on the name that already links to it.
 *
 * Nothing in here may be load-bearing for the decision the surrounding row is making: touch has
 * neither hover nor a focus ring, so the card never opens there. That is also why this wraps the
 * link rather than a help icon — the fallback has to be where the same tap already goes.
 *
 * Keyboard readers do get it: UI SDK's hover card opens on keyboard focus as well as on hover.
 */
export function PracticeDetailHoverCard({ practice, children }: PracticeDetailHoverCardProps) {
	const options = useWorkOptions();
	const definition = currentDefinition(practice);
	const why = definition.guidance.whyItMatters?.trim();
	const good = definition.guidance.whatGoodLooksLike?.trim();
	if (!hasText(why) && !hasText(good)) {
		return children;
	}

	return (
		<HoverCard>
			<HoverCardTrigger render={children} />
			{/* `align="start"`: centred on a name that runs most of the row's width, the card would
			    start somewhere the eye did not leave. */}
			<HoverCardContent align="start" className="w-80 space-y-2">
				<p className="font-medium">{definition.name}</p>
				{hasText(why) && <p className="text-muted-foreground">{why}</p>}
				{hasText(good) && (
					<p className="text-muted-foreground">
						<span className="text-foreground">What good looks like: </span>
						{good}
					</p>
				)}
				<p className="text-xs text-muted-foreground">
					Reviews: {itemKindLabel(practice.kind, 1, options)}
				</p>
			</HoverCardContent>
		</HoverCard>
	);
}
