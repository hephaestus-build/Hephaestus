import type { LoginSettings } from "@/integrations/login";
import { adapter } from "./integration";

export const login = {
	type: "GITLAB",
	name: adapter.name,
	mark: adapter.mark,
	choice: { order: 1, label: "GitLab / self-hosted GitLab", initial: true },
	instance: { address: "origin", example: "https://gitlab.example.com" },
} satisfies LoginSettings;
