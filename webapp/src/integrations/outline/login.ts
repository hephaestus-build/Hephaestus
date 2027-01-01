import type { LoginSettings } from "@/domain/integrations/login";
import { tool } from "./tool";

export const login = {
	type: "OUTLINE",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 5, label: "Outline (connect only)" },
	instance: { address: "origin", example: "https://outline.example.com" },
	documents: true,
	scopes: "read",
	rationale: "Match the documents you write to you.",
} satisfies LoginSettings;
