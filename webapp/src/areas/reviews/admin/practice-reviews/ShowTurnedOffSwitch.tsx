import { cn } from "cn";
import { useId } from "react";

import type { Practice } from "@/api/types.gen";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";

/** What decides whether a practice is turned off: its practice setup as it is now. */
export type CurrentPractice = Pick<Practice, "slug" | "feedbackMode">;

// Do not hide checks while practice settings are loading; the current feedback mode determines visibility.
export function isTurnedOff(
	slug: string,
	practices: readonly CurrentPractice[] | undefined,
): boolean {
	if (practices === undefined) {
		return false;
	}
	const practice = practices.find((candidate) => candidate.slug === slug);
	return practice === undefined || practice.feedbackMode.effective === "OFF";
}

export interface ShowTurnedOffSwitchProps {
	checked: boolean;
	onCheckedChange: (checked: boolean) => void;
	/** How many practices the switch hides while it is off; the label says it when there are some, and keeps its place when there are none. */
	hidden?: number;
}

/** "Show turned-off practices", off by default, wherever practices are listed for review. */
export function ShowTurnedOffSwitch({
	checked,
	onCheckedChange,
	hidden,
}: ShowTurnedOffSwitchProps) {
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
				Show turned-off practices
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
