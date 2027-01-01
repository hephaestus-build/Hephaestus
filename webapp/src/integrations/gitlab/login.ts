import type { LoginSettings } from "@/domain/integrations/login";
import { tool } from "./tool";

export const login = {
	type: "GITLAB",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 1, label: "GitLab / self-hosted GitLab", initial: true },
	instance: { address: "origin", example: "https://gitlab.example.com" },
} satisfies LoginSettings;
