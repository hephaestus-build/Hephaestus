import { CircleAlert } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

import { focusFormError, type FormError } from "./form-error";

export interface FormErrorSummaryProps {
	errors: FormError[];
	className?: string;
}

/**
 * Every reason why a submit was refused, each a link to its field.
 *
 * **Use it** above the fields of a form that the server or the client refused, when the form is longer than one screen or has more than one error.
 * **Not for** a failed request with no field to correct: use `QueryErrorAlert`. Not for the only message of a field: the field shows its own error too.
 *
 * It is announced and never takes focus. Focus goes to the first invalid field, which is the place that
 * fixes the error. With no errors, it renders nothing.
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
