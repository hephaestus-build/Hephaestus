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
 * The words say that paid models wait, and name who chooses: an instance admin chooses the
 * shared-model budget, and a workspace admin chooses the provider cap. Each console renders the purses
 * whose reader is not the chooser too.
 */
function copyFor(purse: Purse, subjectName: string | null): Copy {
	if (subjectName === null) {
		return purse === "OWN_PROVIDER"
			? {
					title: "Choose a cap for your own provider",
					body: "Paid models on your provider are paused. Choose a monthly cap or No limit.",
				}
			: {
					title: "No shared-model budget set",
					body: "Paid shared models are paused until an instance admin sets a monthly budget or selects No limit for this workspace.",
				};
	}
	return purse === "SHARED"
		? {
				title: `${subjectName} has no shared-model budget yet`,
				body: "Paid shared models are paused. Choose a monthly budget or No limit.",
			}
		: {
				title: `${subjectName} has no provider cap yet`,
				body: `Paid models on this workspace’s provider are paused until ${subjectName}’s admins set a monthly cap or select No limit.`,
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
