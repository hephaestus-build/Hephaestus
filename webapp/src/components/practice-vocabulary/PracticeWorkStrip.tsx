import { CheckIcon, DotIcon, HelpCircleIcon, MinusIcon } from "lucide-react";
import type { ComponentType, ReactNode } from "react";
import type { Outcome } from "./outcome-defs";

export interface PracticeWorkMark {
	id: string;
	label: string;
	outcome: Outcome;
}

const MARKS: Record<Outcome, ComponentType<{ className?: string; "aria-hidden"?: boolean }>> = {
	MET: CheckIcon,
	NOT_MET: DotIcon,
	DOES_NOT_APPLY: MinusIcon,
	COULD_NOT_DETERMINE: HelpCircleIcon,
};

export function PracticeWorkOutcomeMark({ outcome }: { outcome: Outcome }) {
	const Icon = MARKS[outcome];
	return <Icon aria-hidden className="size-4 shrink-0" />;
}

interface PracticeWorkStripProps {
	marks: readonly PracticeWorkMark[];
	openHistory: ReactNode;
}

export function PracticeWorkStrip({ marks, openHistory }: PracticeWorkStripProps) {
	if (marks.length === 0) {
		return null;
	}
	const latest = marks.slice(-5);
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
			<ul aria-label="Latest reviews of your work for this practice" className="flex gap-2">
				{latest.map((mark) => (
					<li key={mark.id} title={mark.label}>
						<PracticeWorkOutcomeMark outcome={mark.outcome} />
						<span className="sr-only">{mark.label}</span>
					</li>
				))}
			</ul>
			{openHistory}
		</div>
	);
}
