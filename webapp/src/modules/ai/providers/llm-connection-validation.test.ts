import { describe, expect, it } from "vitest";

import { validateLlmConnectionForm } from "./llm-connection-validation";

describe("validateLlmConnectionForm", () => {
	it("accepts a plain provider endpoint", () => {
		expect(
			validateLlmConnectionForm({ displayName: "OpenAI", baseUrl: "https://api.openai.com/v1" }),
		).toStrictEqual({});
	});

	it("rejects a base URL that is not a URL", () => {
		const errors = validateLlmConnectionForm({ displayName: "OpenAI", baseUrl: "api.openai.com" });
		expect(errors.baseUrl).toMatch(/full URL/u);
	});

	it("rejects a URL carrying a credential, which would leak the key into logs", () => {
		const errors = validateLlmConnectionForm({
			displayName: "Gateway",
			baseUrl: "https://gw.example.com/v1?api-key=SECRET",
		});
		expect(errors.baseUrl).toMatch(/credentials, query string or fragment/u);
	});

	it("skips the base URL on edit, where the form cannot change it", () => {
		expect(validateLlmConnectionForm({ displayName: "OpenAI" })).toStrictEqual({});
	});

	it("requires a display name", () => {
		const errors = validateLlmConnectionForm({
			displayName: "   ",
			baseUrl: "https://api.openai.com/v1",
		});
		expect(errors.displayName).toMatch(/Enter a display name/u);
	});
});
