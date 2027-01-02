import { describe, expect, it } from "vitest";

import { validateLlmModelForm } from "./llm-model-validation";

const validModel = {
	displayName: "GPT-5 mini",
	upstreamModelId: "openai/gpt-5-mini",
	contextWindow: "",
	maxOutputTokens: "",
	imageTokens: "",
	pricingMode: "UNPRICED" as const,
};

describe("validateLlmModelForm", () => {
	it("accepts an unpriced model with no token limits", () => {
		expect(validateLlmModelForm(validModel)).toStrictEqual({});
	});

	it("rejects a negative token limit, which the number input's min alone cannot", () => {
		const errors = validateLlmModelForm({ ...validModel, maxOutputTokens: "-1" });
		expect(errors.maxOutputTokens).toMatch(/whole number/u);
	});

	it("rejects a fractional token limit", () => {
		const errors = validateLlmModelForm({ ...validModel, contextWindow: "1.5" });
		expect(errors.contextWindow).toMatch(/whole number/u);
	});

	it("rejects a token count the server's int column cannot hold", () => {
		expect(
			validateLlmModelForm({ ...validModel, contextWindow: "2147483648" }).contextWindow,
		).toMatch(/2,147,483,647 tokens or fewer/u);
		expect(
			validateLlmModelForm({ ...validModel, contextWindow: "2147483647" }).contextWindow,
		).toBeUndefined();
	});

	it.each(["0", "512001"])("rejects %s input tokens for an image", (imageTokens) => {
		expect(validateLlmModelForm({ ...validModel, imageTokens }).imageTokens).toBe(
			"Enter 1 to 512,000 tokens, or leave it blank.",
		);
	});

	it.each(["1", "512000"])("accepts %s input tokens for an image", (imageTokens) => {
		expect(validateLlmModelForm({ ...validModel, imageTokens })).toStrictEqual({});
	});

	it("requires both rates once the model is priced", () => {
		const errors = validateLlmModelForm({
			...validModel,
			pricingMode: "PRICED",
			per1mInputUsd: 1.25,
		});
		expect(errors.per1mOutputUsd).toMatch(/Required/u);
		expect(errors.per1mInputUsd).toBeUndefined();
	});

	it("rejects a negative rate", () => {
		const errors = validateLlmModelForm({
			...validModel,
			pricingMode: "PRICED",
			per1mInputUsd: -1,
			per1mOutputUsd: 2,
		});
		expect(errors.per1mInputUsd).toMatch(/rate of 0 or more/u);
	});

	it("rejects an all-zero price, which would record verified $0 spend forever", () => {
		const errors = validateLlmModelForm({
			...validModel,
			pricingMode: "PRICED",
			per1mInputUsd: 0,
			per1mOutputUsd: 0,
		});
		expect(errors.per1mInputUsd).toMatch(/above zero/u);
		expect(errors.per1mInputUsd).toContain("choose No metered API cost");
	});

	it("accepts a price where only one rate is above zero", () => {
		expect(
			validateLlmModelForm({
				...validModel,
				pricingMode: "PRICED",
				per1mInputUsd: 0,
				per1mOutputUsd: 3,
			}),
		).toStrictEqual({});
	});

	it("requires a note for a no-charge model", () => {
		const errors = validateLlmModelForm({ ...validModel, pricingMode: "NO_CHARGE", note: " " });
		expect(errors.note).toMatch(/why no metered API rate applies/u);
	});

	it("skips the upstream id on edit, where the form cannot change it", () => {
		expect(validateLlmModelForm({ ...validModel, upstreamModelId: undefined })).toStrictEqual({});
	});

	it("keeps an undeclared model saveable, so upgraded catalogs are not locked", () => {
		expect(validateLlmModelForm(validModel)).toStrictEqual({});
	});

	it("accepts a declared operator without claiming to verify the provider agreement", () => {
		const declared = { ...validModel, operatedBy: "PROVIDER" } as const;
		expect(validateLlmModelForm(declared)).toStrictEqual({});
	});

	it("bounds the admin note to the column that stores it", () => {
		const errors = validateLlmModelForm({ ...validModel, dataHandlingNote: "x".repeat(201) });
		expect(errors.dataHandlingNote).toMatch(/200 characters or fewer/u);
	});
});
