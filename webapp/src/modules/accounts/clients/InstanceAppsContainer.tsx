import { listInstanceAppsOptions } from "@/api/@tanstack/react-query.gen";
import { registerInstanceApp, removeInstanceApp, updateInstanceApp } from "@/api/sdk.gen";
import { IntegrationAppsContainer } from "./IntegrationAppsContainer";
import type { AppChange } from "./shared/app-change";

async function save(change: AppChange) {
	switch (change.mode) {
		case "register": {
			return registerInstanceApp({ body: change.body, throwOnError: true });
		}
		case "update": {
			return updateInstanceApp({ path: { id: change.id }, body: change.body, throwOnError: true });
		}
		case "remove": {
			return removeInstanceApp({ path: { id: change.id }, throwOnError: true });
		}
	}
}

/** The apps that the installation offers to every organization. */
export function InstanceAppsContainer() {
	return (
		<IntegrationAppsContainer scope="instance" options={listInstanceAppsOptions()} onSave={save} />
	);
}
