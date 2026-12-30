import type { LoginSettings } from "@/integrations/login";
import { tool } from "./tool";

export const login = {
	type: "GITHUB",
	name: tool.name,
	mark: tool.mark,
	choice: { order: 0 },
} satisfies LoginSettings;
