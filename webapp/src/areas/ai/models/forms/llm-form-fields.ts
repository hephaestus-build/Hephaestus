import { z } from "zod";

/**
 * The LLM forms set `noValidate`, so the native constraint attributes never fire and this is the
 * only thing enforcing them.
 *
 * Deliberately does not mirror the server's instance-state rules (host resolution, egress allowlist,
 * loopback): guessing at those here would reject setups an operator has legitimately enabled.
 */

export type FieldErrors<TField extends string> = Partial<Record<TField, string>>;

/** `fields` is the form's own field list: an issue against anything else is not one a form can show. */
export function firstIssuePerField<TField extends string>(
	error: z.ZodError,
	fields: readonly TField[],
): FieldErrors<TField> {
	const errors: FieldErrors<TField> = {};
	for (const issue of error.issues) {
		const field = fields.find((candidate) => candidate === issue.path[0]);
		if (field !== undefined && errors[field] === undefined) {
			errors[field] = issue.message;
		}
	}
	return errors;
}

export const displayNameSchema = z
	.string()
	.trim()
	.min(1, "Enter a display name.")
	.max(128, "Use 128 characters or fewer.");
