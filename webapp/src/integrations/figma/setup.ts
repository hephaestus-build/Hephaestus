import type { Setup } from "@/integrations/setup";
import { TOKEN } from "@/integrations/setup-words";
import { adapter } from "./integration";

export const setup = {
	source: adapter,
	scope: { one: "board", many: "boards" },
	credentials: TOKEN,
} satisfies Setup;
