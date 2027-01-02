const route = "route" as const;

/** The link that invites a person to a workspace. It opens without a sign-in. */
export const organizationRoutes = [
	{
		type: route,
		path: "/join/$workspaceSlug",
		file: "modules/organizations/workspaces/join/join.route.tsx",
	},
];

/** The pages of the person who signed in. */
export const organizationSignedInRoutes = [
	{
		type: route,
		path: "/join/$workspaceSlug/confirm",
		file: "modules/organizations/workspaces/join/confirm-join.route.tsx",
	},
	{
		type: route,
		path: "/pair",
		file: "modules/organizations/workspaces/pairing/pair.route.tsx",
	},
];
