import type { LoginSettings } from "@/domain/integrations/login";
import { tool } from "./tool";

export const login = {
	type: "FIGMA",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 4 },
	managed: true,
	pairingPriority: 1,
} satisfies LoginSettings;
