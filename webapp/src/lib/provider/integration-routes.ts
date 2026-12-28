export const DETAIL_ROUTE = {
	GITHUB: "/w/$workspaceSlug/admin/integrations/scm",
	GITLAB: "/w/$workspaceSlug/admin/integrations/scm",
	SLACK: "/w/$workspaceSlug/admin/integrations/slack",
	OUTLINE: "/w/$workspaceSlug/admin/integrations/outline",
	FIGMA: undefined,
} as const satisfies Record<string, string | undefined>;
