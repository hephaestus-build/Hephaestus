import { notificationRoutes } from "#routes/notifications";

export const routes = {
	type: "root" as const,
	file: "routes/__root.tsx",
	children: [
		{ type: "physical" as const, directory: "routes", pathPrefix: "" },
		...notificationRoutes,
	],
};
