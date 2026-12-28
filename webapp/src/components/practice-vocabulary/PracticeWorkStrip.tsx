import type { ReactNode } from "react";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { formatShortDay } from "@/lib/dates";
import { OUTCOME_DEFS, type Outcome } from "./outcome-defs";

export interface PracticeWorkMark {
	id: string;
	work: string;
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
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
			<ul aria-label="Latest reviews of your work for this practice" className="flex gap-1">
				{latest.map(({ id, work, at, outcome }) => {
					const { icon: Icon, label, badgeVariant } = definitionFor(OUTCOME_DEFS, outcome);
					const title = `${work} · ${formatShortDay(at)} · ${label}`;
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
								<TooltipContent>{title}</TooltipContent>
							</Tooltip>
						</li>
					);
				})}
			</ul>
			{openHistory}
		</div>
	);
}
