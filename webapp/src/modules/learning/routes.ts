const route = "route" as const;

/** The pages that a member of the workspace opens. */
export const learningRoutes = [
	{ type: route, path: "/learning/", file: "modules/learning/entry/learning.route.tsx" },
	{
		type: route,
		path: "/learning/outcomes/",
		file: "modules/learning/outcomes/outcomes.route.tsx",
	},
	{
		type: route,
		path: "/learning/outcomes/$key",
		file: "modules/learning/outcomes/outcome.route.tsx",
	},
	{
		type: route,
		path: "/learning/activities/",
		file: "modules/learning/activities/activities.route.tsx",
	},
	{
		type: route,
		path: "/learning/activities/$key",
		file: "modules/learning/activities/activity.route.tsx",
	},
	{
		type: route,
		path: "/learning/resources/",
		file: "modules/learning/resources/resources.route.tsx",
	},
	{
		type: route,
		path: "/learning/resources/$key",
		file: "modules/learning/resources/resource.route.tsx",
	},
];

/** The pages under Manage, for the admins of the workspace. */
export const learningManageRoutes = [
	{ type: route, path: "/learning/", file: "modules/learning/entry/manage.route.tsx" },
	{
		type: route,
		path: "/learning/outcomes/",
		file: "modules/learning/outcomes/manage-outcomes.route.tsx",
	},
	{
		type: route,
		path: "/learning/outcomes/$key",
		file: "modules/learning/outcomes/manage-outcome.route.tsx",
	},
	{
		type: route,
		path: "/learning/activities/",
		file: "modules/learning/activities/manage-activities.route.tsx",
	},
	{
		type: route,
		path: "/learning/activities/$key",
		file: "modules/learning/activities/manage-activity.route.tsx",
	},
	{
		type: route,
		path: "/learning/resources/",
		file: "modules/learning/resources/manage-resources.route.tsx",
	},
	{
		type: route,
		path: "/learning/resources/$key",
		file: "modules/learning/resources/manage-resource.route.tsx",
	},
	{ type: route, path: "/learning/catalog", file: "modules/learning/entry/catalog.route.tsx" },
	{ type: route, path: "/learning/releases", file: "modules/learning/entry/releases.route.tsx" },
];

/** The catalog of the instance, for its admins. */
export const learningInstanceRoutes = [
	{
		type: route,
		path: "/learning-catalog/",
		file: "modules/learning/entry/catalog/learning-catalog.route.tsx",
	},
	{
		type: route,
		path: "/learning-catalog/$key",
		file: "modules/learning/entry/catalog/catalog-entry.route.tsx",
	},
];
