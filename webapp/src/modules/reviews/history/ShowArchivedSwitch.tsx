import { cn } from "cn";
import { useId } from "react";

import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";

import type { CurrentPractice } from "./practice-facet";

/** True when the workspace archived the practice, or has no such practice. */
export function isArchived(
	key: string,
	practices: readonly CurrentPractice[] | undefined,
): boolean {
	// While the practices load, nothing is hidden: the table cannot know yet which are archived.
	return (
		practices !== undefined && practices.find((entry) => entry.key === key)?.state !== "ACTIVE"
	);
}

export interface ShowArchivedSwitchProps {
	checked: boolean;
	onCheckedChange: (checked: boolean) => void;
	/** How many practices the switch hides while it is off; the label says it when there are some, and keeps its place when there are none. */
	hidden?: number;
}

/** "Show archived practices", off by default, wherever practices are listed for review. */
export function ShowArchivedSwitch({ checked, onCheckedChange, hidden }: ShowArchivedSwitchProps) {
	const id = useId();
	const labelId = `${id}-label`;
	return (
		// Not a `Field`: that fills its row, and this sits beside the filters it belongs to.
		<div className="flex min-h-9 items-center gap-2">
			<Switch
				id={id}
				aria-labelledby={labelId}
				size="sm"
				checked={checked}
				onCheckedChange={onCheckedChange}
			/>
			<Label id={labelId} htmlFor={id} className="block font-normal">
				Show archived practices
				{hidden !== undefined && (
					<>
						{" "}
						{/* The count keeps the place of two digits while there is none, so the row of filters does not wrap when the practices arrive. */}
						<span className="inline-grid text-xs whitespace-nowrap text-muted-foreground tabular-nums">
							<span aria-hidden className="invisible col-start-1 row-start-1">
								(00 hidden)
							</span>
							<span
								className={cn("col-start-1 row-start-1", (checked || hidden === 0) && "invisible")}
							>
								({hidden} hidden)
							</span>
						</span>
					</>
				)}
			</Label>
		</div>
	);
}
