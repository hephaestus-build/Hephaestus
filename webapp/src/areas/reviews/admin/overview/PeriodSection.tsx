import type { ReactNode } from "react";

import type { ReviewRange } from "@/areas/reviews/admin/practice-reviews/review-range";
import { Section } from "@/components/patterns/page/Section";
import type { FilterOption } from "@/components/patterns/results/FilterToggle";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";

import type { PeriodState, PeriodView } from "./overview-period";

export interface PeriodSectionProps {
	state: PeriodState;
	/** The chosen range. The figures name their own while this one loads. */
	range: ReviewRange;
	onRangeChange: (range: ReviewRange) => void;
}

/** The figures of a period under the control that chooses it, which stays while they load or fail. */
export function PeriodSection({
	title,
	options,
	state,
	range,
	onRangeChange,
	children,
}: PeriodSectionProps & {
	title: string;
	options: readonly FilterOption<ReviewRange>[];
	children: (view: PeriodView) => ReactNode;
}) {
	return (
		<Section
			title={title}
			actions={
				<RangeControls
					options={options}
					range={range}
					onRangeChange={onRangeChange}
					updating={state.status === "ready" && state.updating === true}
				/>
			}
		>
			{state.status === "loading" && (
				<Skeleton className="h-96 w-full" role="status" aria-label="Loading activity…" />
			)}
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load review activity" {...state} />
			)}
			{state.status === "ready" && children(state)}
		</Section>
	);
}
