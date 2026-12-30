import type { LoginSettings } from "@/integrations/login";
import { adapter } from "./integration";

export const login = {
	type: "GITHUB",
	name: adapter.name,
	mark: adapter.mark,
	choice: { order: 0 },
} satisfies LoginSettings;
