import type { LoginSettings } from "@/domain/accounts/login";
import { tool } from "./tool";

export const login = {
	type: "FIGMA",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 4 },
	managed: true,
	setup: "People can sign in with Figma. Register this redirect URI in your Figma app.",
	installedClient: { kind: "FIGMA_PLUGIN", name: "Figma plugin" },
	pairingPriority: 1,
} satisfies LoginSettings;
