import type { LoginSettings } from "@/domain/accounts/login";
import { tool } from "./tool";

export const login = {
	type: "GITHUB",
	name: tool.name,
	mark: tool.mark,
	choice: {
		order: 0,
		label: "GitHub.com or GitHub Enterprise Server",
		firstAdministrator: true,
	},
	instance: { address: "origin", example: "https://github.com", initial: "https://github.com" },
	setup:
		"For GitHub Enterprise Server, replace https://github.com with the server address. Register this callback URL in your app.",
} satisfies LoginSettings;
