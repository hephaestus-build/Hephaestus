import type { LoginSettings } from "@/domain/accounts/login";
import { tool } from "./tool";

export const login = {
	type: "OUTLINE",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 5, label: "Outline (connect only)" },
	instance: { address: "origin", example: "https://outline.example.com" },
	setup:
		"Connecting Outline identifies the authors of documents. In Outline, create an OAuth app under Settings → Applications and register this redirect URI.",
	scopes: "read",
	rationale: "Match the documents you write to you.",
} satisfies LoginSettings;
