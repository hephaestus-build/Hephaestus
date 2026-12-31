import { tools } from "@/integrations/tools";

export const teamNames = tools.flatMap(({ nouns }) => nouns?.get("scm.team") ?? []);
