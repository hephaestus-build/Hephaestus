export const DETAIL_ROUTE = {
	GITHUB: "/w/$workspaceSlug/integrations/github",
	GITLAB: "/w/$workspaceSlug/integrations/gitlab",
	SLACK: "/w/$workspaceSlug/integrations/slack",
	OUTLINE: "/w/$workspaceSlug/integrations/outline",
	FIGMA: undefined,
} as const satisfies Record<string, string | undefined>;
