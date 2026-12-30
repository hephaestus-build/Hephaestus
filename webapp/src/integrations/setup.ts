import type { ScopeWords } from "@/api/types.gen";
import { providerGrammar } from "@/integrations/items/grammar";
import { article } from "@/integrations/items/phrasing";

const grammar = providerGrammar({ kinds: [] });
export const workspaceCreation = {
	github: {
		source: grammar.source({ provider: "GITHUB" }),
		description: "Install the Hephaestus GitHub App and choose which repositories to monitor.",
		to: "/workspaces/new/github",
	},
	gitlab: {
		source: grammar.source({ provider: "GITLAB" }),
		description: "Connect with an access token and select a group to monitor.",
		to: "/workspaces/new/gitlab",
	},
} as const;

interface SourceSettings {
	scope?: ScopeWords;

	select?: (name: string) => string;
	syncProgress?: boolean;
}

/** Get started has no catalog. Settings can also supply the connection's own scope words. */
export function workSourceSettings(provider: string, scope?: ScopeWords): SourceSettings {
	switch (provider) {
		case "GITHUB":
		case "GITLAB": {
			const noun =
				scope ??
				(provider === "GITLAB"
					? { one: "project", many: "projects" }
					: { one: "repository", many: "repositories" });
			return {
				scope: noun,

				syncProgress: true,
				select: (name) =>
					`Add ${article(noun)} to ${name}, or include one in Review scope, so that Hephaestus has work to review.`,
			};
		}
		case "SLACK": {
			const noun = scope ?? { one: "channel", many: "channels" };
			return {
				scope: noun,
				select: (name) => `Choose ${article(noun)} to monitor in ${name}.`,
			};
		}
		case "OUTLINE": {
			const noun = scope ?? { one: "collection", many: "collections" };
			return {
				scope: noun,
				select: (name) => `Select ${article(noun)} to sync from ${name}.`,
			};
		}
		case "FIGMA": {
			return { scope: scope ?? { one: "board", many: "boards" } };
		}
		default: {
			return { scope };
		}
	}
}
