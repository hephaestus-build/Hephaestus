import type { ScopeWords } from "@/api/types.gen";
import { article } from "@/domain/items/work-nouns";

export function selectForReview(scope: ScopeWords, name: string) {
	return `Add ${article(scope)} to ${name}, or include one in Review scope, so that Hephaestus has work to review.`;
}

export const TOKEN = {
	credential: "token",
	replace: "Enter a new token on the tool’s page.",
	webhookAccess:
		"Give the token permission to manage webhooks. If the token already has the permission, ask your instance operator to check the server log.",
};
