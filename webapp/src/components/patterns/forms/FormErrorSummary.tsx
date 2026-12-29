import { CircleAlert } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

import { focusFormError, type FormError } from "./form-error";

export interface FormErrorSummaryProps {
	errors: FormError[];
	className?: string;
}

/**
 * Every reason a submit was refused, linking to the field each one is about.
 *
 * Announced but never focused. [GOV.UK](https://design-system.service.gov.uk/components/error-summary/)
 * moves focus to the summary; this repo focuses the first invalid field instead, so there is one
 * focus target and it is the one that fixes the error.
 */
export function FormErrorSummary({ errors, className }: FormErrorSummaryProps) {
	if (errors.length === 0) {
		return null;
	}

	return (
		<Alert variant="destructive" className={className}>
			<CircleAlert />
			<AlertTitle>
				<h2>
					{errors.length === 1 ? "There is a problem" : `There are ${errors.length} problems`}
				</h2>
			</AlertTitle>
			<AlertDescription>
				<ul className="list-disc space-y-1 ps-4">
					{errors.map((error) => (
						<li key={`${error.fieldId}:${error.message}`}>
							<a
								target="_self"
								href={`#${error.fieldId}`}
								className="inline-block min-h-6 rounded-sm underline underline-offset-4 focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-hidden"
								// The link alone would add a history entry and could not reveal the field first.
								onClick={(event) => {
									event.preventDefault();
									focusFormError(error);
								}}
							>
								{error.message}
							</a>
						</li>
					))}
				</ul>
			</AlertDescription>
		</Alert>
	);
}
