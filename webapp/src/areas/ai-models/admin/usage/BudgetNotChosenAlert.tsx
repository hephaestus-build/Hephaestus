import { CircleDashed } from "lucide-react";

import type { Purse } from "@/areas/ai-models/vocabulary/purse-defs";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

export interface BudgetNotChosenAlertProps {
	purse: Purse;
	/** The workspace's name on the instance console. `null` on the workspace's own page. */
	subjectName: string | null;
}

interface Copy {
	title: string;
	body: string;
}

/**
 * The words name who chooses: an instance admin chooses the shared-model budget, and a workspace
 * admin chooses the provider cap. Each console renders the purses whose reader is not the chooser too.
 */
function copyFor(purse: Purse, subjectName: string | null): Copy {
	if (subjectName === null) {
		return purse === "OWN_PROVIDER"
			? {
					title: "Choose a cap for your own provider",
					body: "Nobody has chosen this cap yet. Choose a monthly amount or No limit.",
				}
			: {
					title: "No shared-model budget is chosen yet",
					body: "An instance admin chooses a monthly amount or No limit for this workspace.",
				};
	}
	return purse === "SHARED"
		? {
				title: `${subjectName} has no shared-model budget yet`,
				body: "Choose a monthly amount or No limit.",
			}
		: {
				title: `${subjectName} has no provider cap yet`,
				body: `${subjectName}’s admins choose a monthly amount or No limit.`,
			};
}

/**
 * Asks for a budget that nobody chose. The console puts the control that chooses beside it, so the alert
 * holds no second one. An upgrade's No limit works as it did, so it asks nothing.
 */
export function BudgetNotChosenAlert({ purse, subjectName }: BudgetNotChosenAlertProps) {
	const { title, body } = copyFor(purse, subjectName);
	return (
		<Alert variant="warning" role="status">
			<CircleDashed aria-hidden />
			<AlertTitle>{title}</AlertTitle>
			<AlertDescription>
				<p>{body}</p>
			</AlertDescription>
		</Alert>
	);
}
