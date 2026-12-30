import { type ReactNode, useId } from "react";

import { type ActivityPeriod, periodLabel } from "./activity-period";

export function ActivityPeriodSection({
	period,
	children,
}: {
	period: ActivityPeriod;
	children: ReactNode;
}) {
	const id = useId();
	return (
		<section aria-labelledby={id}>
			<h2 id={id} className="sr-only">
				{periodLabel(period)}
			</h2>
			{children}
		</section>
	);
}
