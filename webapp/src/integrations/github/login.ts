import type { LoginSettings } from "@/domain/integrations/login";
import { tool } from "./tool";

export const login = {
	type: "GITHUB",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 0, label: "GitHub.com or GitHub Enterprise Server" },
	instance: { address: "origin", example: "https://github.com", initial: "https://github.com" },
} satisfies LoginSettings;
