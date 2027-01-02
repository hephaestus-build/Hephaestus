import { z } from "zod";
import { displayNameSchema, type FieldErrors, firstIssuePerField } from "./llm-form-fields";

/** Credentials, query and fragment are rejected: that is how a gateway URL smuggles a key into logs. */
const baseUrlSchema = z
	.string()
	.trim()
	.min(1, "Enter a base URL.")
	.max(2048, "Use 2048 characters or fewer.")
	.superRefine((value, ctx) => {
		let url: URL;
		try {
			url = new URL(value);
		} catch {
			ctx.addIssue({
				code: "custom",
				message: "Enter a full URL, including https://, for example https://api.openai.com/v1.",
			});
			return;
		}
		if (url.protocol !== "https:" && url.protocol !== "http:") {
			ctx.addIssue({
				code: "custom",
				message: "Enter a full URL, including https://, for example https://api.openai.com/v1.",
			});
			return;
		}
		if (url.username !== "" || url.password !== "" || url.search !== "" || url.hash !== "") {
			ctx.addIssue({
				code: "custom",
				message: "Remove any credentials, query string or fragment from the URL.",
			});
		}
	});

const LLM_CONNECTION_FORM_FIELDS = ["displayName", "baseUrl"] as const;

export type LlmConnectionFormField = (typeof LLM_CONNECTION_FORM_FIELDS)[number];

export interface LlmConnectionFormValue {
	displayName: string;
	/** Omitted when editing: the endpoint is immutable. */
	baseUrl?: string;
}

const llmConnectionFormSchema = z.object({
	displayName: displayNameSchema,
	baseUrl: baseUrlSchema.optional(),
});

export function validateLlmConnectionForm(
	value: LlmConnectionFormValue,
): FieldErrors<LlmConnectionFormField> {
	const result = llmConnectionFormSchema.safeParse(value);
	return result.success ? {} : firstIssuePerField(result.error, LLM_CONNECTION_FORM_FIELDS);
}
