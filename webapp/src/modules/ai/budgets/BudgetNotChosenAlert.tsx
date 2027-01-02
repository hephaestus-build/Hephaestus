import { CircleDashed } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import type { Purse } from "@/modules/ai/usage/purse-defs";

export interface BudgetNotChosenAlertProps {
	purse: Purse;
	/** The workspace's name on the organization’s page. `null` on the workspace's own page. */
	subjectName: string | null;
}

interface Copy {
	title: string;
	body: string;
}

/**
 * The words say that paid models wait, and name who chooses: an organization admin chooses the
 * shared-model budget, and a workspace admin chooses the provider cap. Each console renders the purses
 * whose reader is not the chooser too.
 */
function copyFor(purse: Purse, subjectName: string | null): Copy {
	if (subjectName === null) {
		return purse === "OWN_PROVIDER"
			? {
					title: "Choose a cap for your own provider",
					body: "Nobody has chosen this cap yet, so paid models on your own provider wait. Choose a monthly amount or No limit.",
				}
			: {
					title: "No shared-model budget is chosen yet",
					body: "Paid shared models wait until an organization admin chooses a monthly amount or No limit for this workspace.",
				};
	}
	return purse === "SHARED"
		? {
				title: `${subjectName} has no shared-model budget yet`,
				body: "Its paid shared models wait. Choose a monthly amount or No limit.",
			}
		: {
				title: `${subjectName} has no provider cap yet`,
				body: `Paid models on its own provider wait until ${subjectName}’s admins choose a monthly amount or No limit.`,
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
