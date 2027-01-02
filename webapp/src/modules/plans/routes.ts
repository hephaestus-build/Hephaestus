const route = "route" as const;

/** The pages that a member of the workspace opens. */
export const planRoutes = [
	{ type: route, path: "/plans/programs", file: "modules/plans/steps/own-programs.route.tsx" },
];

/** The pages under Manage, for the admins of the workspace. */
export const planManageRoutes = [
	{ type: route, path: "/plans/programs/", file: "modules/plans/programs/programs.route.tsx" },
	{
		type: route,
		path: "/plans/programs/$programId",
		file: "modules/plans/programs/program.route.tsx",
	},
];
