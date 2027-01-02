import { InfoIcon } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { problemStatusOf } from "@/lib/problem-detail";

import { QueryErrorAlert } from "./QueryErrorAlert";

/**
 * **Use it** above a list whose rows save at once, when a change or a deletion failed. After a conflict, the
 * list must already show what is saved.
 */
export function ChangeFailedAlert({ error }: { error: unknown }) {
	if (problemStatusOf(error) !== 409) {
		return <QueryErrorAlert error={error} title="We could not apply your change" />;
	}
	return (
		<Alert variant="warning" urgent>
			<InfoIcon />
			<AlertTitle>This changed elsewhere</AlertTitle>
			<AlertDescription>
				Hephaestus did not apply your change. You now see what is saved. Try again if you still want
				the change.
			</AlertDescription>
		</Alert>
	);
}
