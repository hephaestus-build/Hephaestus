import type { LoginSettings } from "@/integrations/login";
import { adapter } from "./integration";

export const login = {
	type: "OUTLINE",
	name: adapter.name,
	mark: adapter.mark,
	choice: { order: 5, label: "Outline (connect only)" },
	instance: { address: "origin", example: "https://outline.example.com" },
	documents: true,
	scopes: "read",
	rationale: "Match the documents you write to you.",
} satisfies LoginSettings;
