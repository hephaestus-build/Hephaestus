import type { ReactNode } from "react";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { formatShortDay } from "@/lib/dates";
import type { ProviderReference } from "@/lib/item-reference";

export interface PracticeWorkMark {
	id: string;
	work: ProviderReference;
	at: Date;
	outcome: Outcome;
}

interface PracticeWorkStripProps {
	marks: readonly PracticeWorkMark[];
	openHistory: ReactNode;
	onOpenResult: (resultId: string) => void;
}

export function PracticeWorkStrip({ marks, openHistory, onOpenResult }: PracticeWorkStripProps) {
	if (marks.length === 0) {
		return null;
	}
	const latest = marks.slice(-5);
	const references = marks.map(({ work }) => work);
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
			<ItemScope items={references}>
				<ul aria-label="Latest reviews of your work for this practice" className="flex gap-1">
					{latest.map(({ id, work, at, outcome }) => {
						const { icon: Icon, label, badgeVariant } = definitionFor(OUTCOME_DEFS, outcome);
						const detail = ` · ${formatShortDay(at)} · ${label}`;
						const title = refText(work, "short", undefined, references) + detail;
						return (
							<li key={id}>
								<Tooltip>
									<TooltipTrigger
										render={
											<Button
												variant="ghost"
												size="icon-sm"
												aria-label={title}
												onClick={() => onOpenResult(id)}
											/>
										}
									>
										<Icon aria-hidden className={statusToneClass(badgeVariant)} />
									</TooltipTrigger>
									<TooltipContent>
										<ItemReference to={work} level="short" interactive={false} />
										{detail}
									</TooltipContent>
								</Tooltip>
							</li>
						);
					})}
				</ul>
			</ItemScope>
			{openHistory}
		</div>
	);
}
