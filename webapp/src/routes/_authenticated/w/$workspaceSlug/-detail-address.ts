import { z } from "zod";

export const reviewSearch = z.object({ view: z.literal("workspace").optional() });

/** The page of an item takes its type as the tools name it: `github.pull_request`. An address from before the types has none. */
export const itemSearch = z.object({ type: z.string().optional().catch(undefined) });
