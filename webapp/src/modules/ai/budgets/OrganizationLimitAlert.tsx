import { TriangleAlert } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { budgetResetDayLabel, currentMonthUtc } from "@/modules/ai/usage/usage-utils";

/** One limit covers every workspace of the organization, so no budget of this workspace can end the pause. */
export function OrganizationLimitAlert({ month = currentMonthUtc() }: { month?: string }) {
	return (
		<Alert variant="warning" role="alert">
			<TriangleAlert aria-hidden />
			<AlertTitle>Paused by your organization’s AI limit</AlertTitle>
			<AlertDescription>
				Paid models are paused until {budgetResetDayLabel(month)} (UTC), or until an organization
				admin raises or removes the limit.
			</AlertDescription>
		</Alert>
	);
}
