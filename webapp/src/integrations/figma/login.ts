import type { LoginSettings } from "@/integrations/login";
import { adapter } from "./integration";

export const login = {
	type: "FIGMA",
	name: adapter.name,
	mark: adapter.mark,
	choice: { order: 4 },
	managed: true,
	pairingPriority: 1,
} satisfies LoginSettings;
