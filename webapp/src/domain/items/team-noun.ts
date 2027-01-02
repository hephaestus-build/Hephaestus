import { tools } from "@/domain/integrations/tools";

export const teamNames = tools.flatMap(({ nouns }) => nouns?.get("scm.team") ?? []);
