import { z } from "zod";

/** Counts come from the provider's rollup or the child issues stored at capture. */
export const subIssueSourceSchema = z.enum(["provider", "children"]);
export type SubIssueSource = z.infer<typeof subIssueSourceSchema>;
