import { listOrganizationAppsOptions } from "@/api/@tanstack/react-query.gen";
import {
	registerOrganizationApp,
	removeOrganizationApp,
	updateOrganizationApp,
} from "@/api/sdk.gen";
import { IntegrationAppsContainer } from "./IntegrationAppsContainer";
import type { AppChange } from "./shared/app-change";

async function save(change: AppChange) {
	switch (change.mode) {
		case "register": {
			return registerOrganizationApp({ body: change.body, throwOnError: true });
		}
		case "update": {
			return updateOrganizationApp({
				path: { id: change.id },
				body: change.body,
				throwOnError: true,
			});
		}
		case "remove": {
			return removeOrganizationApp({ path: { id: change.id }, throwOnError: true });
		}
	}
}

/** The apps that the workspaces of this organization share. */
export function OrganizationAppsContainer() {
	return (
		<IntegrationAppsContainer
			scope="organization"
			options={listOrganizationAppsOptions()}
			onSave={save}
		/>
	);
}
