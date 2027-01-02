const route = "route" as const;

/** The pages that open without a sign-in. */
export const accountRoutes = [
	{ type: route, path: "/consent", file: "modules/accounts/privacy/consent.route.tsx" },
	{ type: route, path: "/login", file: "modules/accounts/signin/login.route.tsx" },
	{ type: route, path: "/auth/callback", file: "modules/accounts/signin/callback.route.tsx" },
	{ type: route, path: "/auth/error", file: "modules/accounts/signin/auth-error.route.tsx" },
	{
		type: route,
		path: "/w/$workspaceSlug/login",
		file: "modules/accounts/signin/workspace-login.route.tsx",
	},
];

/** The pages of the person who signed in. */
export const accountSignedInRoutes = [
	{
		type: route,
		path: "/verify-passkey",
		file: "modules/accounts/signin/verify-passkey.route.tsx",
	},
	{
		type: route,
		path: "/mcp/authorize",
		file: "modules/accounts/clients/mcp-authorize.route.tsx",
	},
];

/** The pages for the admins of the installation. */
export const accountAdminRoutes = [
	{
		type: route,
		path: "/login-providers",
		file: "modules/accounts/signin/login-providers.route.tsx",
	},
];
