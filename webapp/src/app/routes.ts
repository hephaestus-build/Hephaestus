import { accountAdminRoutes, accountRoutes, accountSignedInRoutes } from "#routes/accounts";
import { learningInstanceRoutes, learningManageRoutes, learningRoutes } from "#routes/learning";
import { notificationRoutes } from "#routes/notifications";
import { organizationRoutes, organizationSignedInRoutes } from "#routes/organizations";
import { planManageRoutes, planRoutes } from "#routes/plans";

const route = "route" as const;
const index = "index" as const;
const physical = "physical" as const;

/**
 * Every address of the app. A module lists its own pages, and they stand here under the layout whose
 * guard they need: a page under the root opens for everybody. The scan of `routes` skips the files
 * named here (`routeFileIgnorePattern` in `vite.config.ts`) and finds their layouts by address.
 */
export const routes = {
	type: "root" as const,
	file: "routes/__root.tsx",
	children: [
		{ type: physical, directory: "routes", pathPrefix: "" },
		...notificationRoutes,
		...accountRoutes,
		...organizationRoutes,
		{
			type: "layout" as const,
			id: "_authenticated",
			file: "routes/_authenticated.tsx",
			children: [
				{
					type: route,
					path: "/w/$workspaceSlug",
					file: "routes/_authenticated/w/$workspaceSlug/route.tsx",
					children: [
						...learningRoutes,
						...planRoutes,
						{
							type: route,
							path: "/admin",
							file: "routes/_authenticated/w/$workspaceSlug/admin/route.tsx",
							children: [
								...learningManageRoutes.map((page) =>
									page.path === "/learning/resources/$key"
										? {
												...page,
												children: [{ type: index, file: "app/practice-reviews.route.tsx" }],
											}
										: page,
								),
								...planManageRoutes,
							],
						},
					],
				},
				...accountSignedInRoutes,
				...organizationSignedInRoutes,
				{
					type: route,
					path: "/admin",
					file: "routes/_authenticated/admin.tsx",
					children: [...accountAdminRoutes, ...learningInstanceRoutes],
				},
			],
		},
	],
};
