import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** A sign-in challenge may outlive the form. Report the unsaved change in either console. */
export function reportConnectionError(error: unknown, title: string) {
	if (stepUpChallengeOf(error) !== undefined) {
		toast.error("Changes were not saved. Confirm access and try again.");
		return;
	}
	toast.error(title, { description: problemDetailOf(error) });
}
