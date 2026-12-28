import type { ReactNode } from "react";

import { Button } from "@/components/ui/button";
import { formatNumber } from "@/lib/numbers";

interface EditListProps {
	/** Number of selectable rows displayed after applying the current filters. */
	visibleCount: number;
	/** Number of displayed rows that the next action will affect. */
	chosenCount: number;
	onChooseVisible: (choose: boolean) => void;
	/** Controls for the chosen rows. */
	children: ReactNode;
}

/** Actions for the chosen rows of a list in edit mode. */
export function EditList({ visibleCount, chosenCount, onChooseVisible, children }: EditListProps) {
	const allChosen = visibleCount > 0 && chosenCount === visibleCount;
	return (
		<div className="flex flex-wrap items-center gap-x-4 gap-y-2 bg-muted/50 px-3 py-2">
			<p role="status" className="text-sm font-medium whitespace-nowrap">
				{formatNumber(chosenCount)} chosen
			</p>
			{children}
			<Button
				variant="outline"
				size="sm"
				disabled={visibleCount === 0}
				onClick={() => onChooseVisible(!allChosen)}
			>
				{allChosen ? "Choose none" : "Choose all"}
			</Button>
		</div>
	);
}
