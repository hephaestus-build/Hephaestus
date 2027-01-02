import { z } from "zod";
import { formatNumber } from "@/lib/numbers";

import type { LlmModel } from "@/api/types.gen";
import { hasText } from "@/lib/text";
import type { PricingMode } from "@/modules/ai/models/llm-pricing";

import {
	displayNameSchema,
	type FieldErrors,
	firstIssuePerField,
} from "@/modules/ai/providers/llm-form-fields";

/** The server stores these as a Java `int`, which rejects anything larger at deserialisation. */
const MAX_TOKEN_COUNT = 2_147_483_647;

const tokenCountSchema = z
	.string()
	.trim()
	.refine(
		(value) => value === "" || /^\d+$/u.test(value),
		"Enter a whole number of tokens, or leave it blank.",
	)
	.refine(
		(value) => value === "" || !/^\d+$/u.test(value) || Number(value) <= MAX_TOKEN_COUNT,
		`Enter ${formatNumber(MAX_TOKEN_COUNT)} tokens or fewer.`,
	);

/** The server refuses a larger image, because no request can hold it. */
const MAX_IMAGE_TOKENS = 512_000;

const imageTokensSchema = tokenCountSchema.refine(
	(value) =>
		value === "" ||
		!/^\d+$/u.test(value) ||
		(Number(value) >= 1 && Number(value) <= MAX_IMAGE_TOKENS),
	`Enter 1 to ${formatNumber(MAX_IMAGE_TOKENS)} tokens, or leave it blank.`,
);

const rateSchema = z
	.number()
	.refine(Number.isFinite, "Enter an amount in USD.")
	.min(0, "Enter a rate of 0 or more.");

const LLM_MODEL_FORM_FIELDS = [
	"displayName",
	"upstreamModelId",
	"contextWindow",
	"maxOutputTokens",
	"imageTokens",
	"pricingMode",
	"per1mInputUsd",
	"per1mOutputUsd",
	"per1mCacheReadUsd",
	"per1mCacheWriteUsd",
	"note",
	"dataHandlingNote",
] as const;

export type LlmModelFormField = (typeof LLM_MODEL_FORM_FIELDS)[number];

export interface LlmModelFormValue {
	displayName: string;
	/** Omitted when editing: the upstream id is immutable. */
	upstreamModelId?: string;
	contextWindow: string;
	maxOutputTokens: string;
	imageTokens: string;
	pricingMode: PricingMode;
	per1mInputUsd?: number;
	per1mOutputUsd?: number;
	per1mCacheReadUsd?: number;
	per1mCacheWriteUsd?: number;
	note?: string;
	operatedBy?: LlmModel["operatedBy"];
	dataHandlingNote?: string;
}

const llmModelFormSchema = z
	.object({
		displayName: displayNameSchema,
		upstreamModelId: z
			.string()
			.trim()
			.min(1, "Enter the upstream model ID.")
			.max(256, "Use 256 characters or fewer.")
			.optional(),
		contextWindow: tokenCountSchema,
		maxOutputTokens: tokenCountSchema,
		imageTokens: imageTokensSchema,
		pricingMode: z.enum(["PRICED", "NO_CHARGE", "UNPRICED"]),
		per1mInputUsd: rateSchema.optional(),
		per1mOutputUsd: rateSchema.optional(),
		per1mCacheReadUsd: rateSchema.optional(),
		per1mCacheWriteUsd: rateSchema.optional(),
		note: z.string().trim().max(500, "Use 500 characters or fewer.").optional(),
		operatedBy: z.enum(["OWN_ORGANISATION", "PROVIDER"]).optional(),
		dataHandlingNote: z.string().trim().max(200, "Use 200 characters or fewer.").optional(),
	})
	.superRefine((value, ctx) => {
		if (value.pricingMode === "PRICED") {
			const rates = [
				value.per1mInputUsd,
				value.per1mOutputUsd,
				value.per1mCacheReadUsd,
				value.per1mCacheWriteUsd,
			];
			if (value.per1mInputUsd == null) {
				ctx.addIssue({
					code: "custom",
					path: ["per1mInputUsd"],
					message: "Required when the model has a price.",
				});
			}
			if (value.per1mOutputUsd == null) {
				ctx.addIssue({
					code: "custom",
					path: ["per1mOutputUsd"],
					message: "Required when the model has a price.",
				});
			}
			const everyRateIsZero = rates.every((rate) => rate == null || rate === 0);
			const inputRateAlreadyFlagged = value.per1mInputUsd == null;
			if (everyRateIsZero && !inputRateAlreadyFlagged) {
				ctx.addIssue({
					code: "custom",
					path: ["per1mInputUsd"],
					message:
						"At least one rate must be above zero. For a model without usage charges, choose No metered API cost.",
				});
			}
		}
		if (value.pricingMode === "NO_CHARGE" && !hasText(value.note?.trim())) {
			ctx.addIssue({
				code: "custom",
				path: ["note"],
				message: "Explain why no metered API rate applies.",
			});
		}
	});

export function validateLlmModelForm(value: LlmModelFormValue): FieldErrors<LlmModelFormField> {
	const result = llmModelFormSchema.safeParse(value);
	return result.success ? {} : firstIssuePerField(result.error, LLM_MODEL_FORM_FIELDS);
}
