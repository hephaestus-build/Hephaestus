import { getProviderLabel } from "./provider-labels";
import { getProviderTerms } from "./provider-terms";

import { ITEM_KIND, itemKindNoun } from "@/lib/item-kinds";

interface IntegrationDetail {
	title?: string;
	description: string;
	resource: { one: string; many: string };
	syncTitle?: string;
	changeColumnLabel?: string;
	repositorySettings?: boolean;
	observationsOnly?: boolean;
	personalSetup?: string;
}

const repositories = {
	one: itemKindNoun(ITEM_KIND.repository, 1),
	many: itemKindNoun(ITEM_KIND.repository, 2),
};
const gitlab = getProviderTerms("GITLAB");
const details = {
	GITHUB: {
		description: "Check connection health, repositories and sync activity in GitHub.",
		resource: repositories,
		syncTitle: "Repository sync state",
		repositorySettings: true,
	},
	GITLAB: {
		description: "Check connection health, projects and sync activity in GitLab.",
		resource: { one: gitlab.repository.toLowerCase(), many: gitlab.repositories.toLowerCase() },
		syncTitle: `${gitlab.repository} sync state`,
		changeColumnLabel: gitlab.pullRequestsShort,
		repositorySettings: true,
	},
	SLACK: {
		description: "Manage the Slack connection and choose which channels to monitor.",
		resource: { one: "channel", many: "channels" },
		syncTitle: "Channel sync state",
		observationsOnly: true,
	},
	OUTLINE: {
		description:
			"Mirror Outline collections so that Hephaestus can use their documents in its answers.",
		resource: { one: "collection", many: "collections" },
		syncTitle: "Collection sync state",
		observationsOnly: true,
	},
	FIGMA: {
		title: "FigJam plugin",
		description: "Review a selection from a FigJam board.",
		resource: {
			one: itemKindNoun(ITEM_KIND.board, 1),
			many: itemKindNoun(ITEM_KIND.board, 2),
		},
		personalSetup:
			"Each person pairs the FigJam plugin. Anyone who opens the board in the plugin can see its feedback.",
	},
} satisfies Record<string, IntegrationDetail>;

const unknown: IntegrationDetail = {
	description: "Check the connection and the work it brings to this workspace.",
	resource: { one: "resource", many: "resources" },
};

export function integrationDetail(kind?: string): IntegrationDetail {
	const known: Readonly<Record<string, IntegrationDetail>> = details;
	return kind !== undefined && Object.hasOwn(known, kind) ? (known[kind] ?? unknown) : unknown;
}

export function integrationPageTitle(kind: string) {
	return integrationDetail(kind).title ?? getProviderLabel(kind);
}
