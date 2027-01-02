import { listWorkspaceAppsOptions } from "@/api/@tanstack/react-query.gen";
import { registerWorkspaceApp, removeWorkspaceApp, updateWorkspaceApp } from "@/api/sdk.gen";
import type { AppChange } from "@/modules/accounts/clients/shared/app-change";

export function workspaceApps(workspaceSlug: string) {
	const path = { workspaceSlug };
	async function save(change: AppChange) {
		switch (change.mode) {
			case "register": {
				return registerWorkspaceApp({ path, body: change.body, throwOnError: true });
			}
			case "update": {
				return updateWorkspaceApp({
					path: { ...path, id: change.id },
					body: change.body,
					throwOnError: true,
				});
			}
			case "remove": {
				return removeWorkspaceApp({ path: { ...path, id: change.id }, throwOnError: true });
			}
		}
	}
	return { options: listWorkspaceAppsOptions({ path }), onSave: save };
}
