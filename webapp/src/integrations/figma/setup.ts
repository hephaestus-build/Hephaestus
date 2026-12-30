import type { Setup } from "@/integrations/setup";
import { TOKEN } from "@/integrations/setup-words";
import { tool } from "./tool";

export const setup = {
	source: tool,
	scope: { one: "board", many: "boards" },
	credentials: TOKEN,
} satisfies Setup;
