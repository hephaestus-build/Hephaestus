import type { Kit } from "#src/reviews/workflows/contract/kit.ts";

declare function workflow(kit: Kit, input?: unknown): Promise<unknown>;
export default workflow;
