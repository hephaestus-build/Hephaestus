import { CircleAlert } from "lucide-react";
import type { ReactNode } from "react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { formatNumber } from "@/lib/numbers";

export interface UnavailableCostAlertProps {
	uses: number;
	/** Where this reader sets the missing rates. Each console names its own place. */
	children: ReactNode;
}

/** Spend totals leave out usage whose cost is unavailable, so both consoles say how much is missing. */
export function UnavailableCostAlert({ uses, children }: UnavailableCostAlertProps) {
	return (
		<Alert variant="warning" role="note">
			<CircleAlert aria-hidden />
			<AlertTitle>
				{uses === 1
					? "1 run has unavailable cost"
					: `${formatNumber(uses)} runs have unavailable cost`}
			</AlertTitle>
			<AlertDescription>
				<p>
					Totals exclude unconfirmed costs, so actual spending may be higher. Rates may be missing
					or measurements unverified. Adding rates only reprices verified usage. {children}
				</p>
			</AlertDescription>
		</Alert>
	);
}
