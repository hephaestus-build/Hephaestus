import { ChevronLeftIcon, ChevronRightIcon, XIcon } from "lucide-react";

import type { LaneSelection } from "@/components/patterns/metrics/DayLanes";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";

interface SelectedDaysProps {
	/** "Wed 16 Dec", or the first and last day of a period. */
	label: string;
	/** `null` when the server withholds the count. */
	reviews: number | null;
	selection: LaneSelection;
	/** The last position on the axis. */
	last: number;
	onSelectionChange: (selection: LaneSelection | undefined) => void;
	onOpenReviews: () => void;
}

/** Names the selected days beside the axis. The arrows move a period by its own length. */
export function SelectedDays({
	label,
	reviews,
	selection: { from, to },
	last,
	onSelectionChange,
	onOpenReviews,
}: SelectedDaysProps) {
	const length = to - from + 1;
	const move = (by: number) => {
		const start = Math.max(0, Math.min(last - length + 1, from + by));
		onSelectionChange({ from: start, to: start + length - 1 });
	};
	return (
		<div className="flex w-full min-w-0 items-center gap-2 text-sm">
			<span className="min-w-0 truncate font-semibold text-foreground">{label}</span>
			{reviews !== null && reviews > 0 && (
				<InlineLink tone="prose" size="xs" onClick={onOpenReviews}>
					<span className="whitespace-nowrap">
						{formatNumber(reviews)} {reviews === 1 ? "review" : "reviews"}
					</span>
				</InlineLink>
			)}
			<span className="ms-auto flex shrink-0 items-center">
				<Button
					variant="ghost"
					size="icon-sm"
					aria-label="Earlier"
					disabled={from === 0}
					onClick={() => move(-length)}
				>
					<ChevronLeftIcon aria-hidden />
				</Button>
				<Button
					variant="ghost"
					size="icon-sm"
					aria-label="Later"
					disabled={to === last}
					onClick={() => move(length)}
				>
					<ChevronRightIcon aria-hidden />
				</Button>
				<Button
					variant="ghost"
					size="icon-sm"
					aria-label="Clear selection"
					onClick={() => onSelectionChange(undefined)}
				>
					<XIcon aria-hidden />
				</Button>
			</span>
		</div>
	);
}
