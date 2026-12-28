import { z } from "zod";

export const accountSearch = z.object({
	q: z.string().max(200).optional().catch(undefined),
	group: z.enum(["admins", "blocked"]).optional().catch(undefined),
});
export type AccountSearch = z.infer<typeof accountSearch>;
