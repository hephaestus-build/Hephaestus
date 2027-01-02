import {
	getIntegrationCatalogOptions,
	listConnectionsOptions,
	checkConnectionOptions,
	readOptions,
} from "@/api/@tanstack/react-query.gen";
import type { CheckConnectionData, ReadData } from "@/api/types.gen";

export const connectionCatalog = (workspaceSlug: string) =>
	getIntegrationCatalogOptions({ path: { workspaceSlug } });

export const workspaceConnections = (workspaceSlug: string) =>
	listConnectionsOptions({ path: { workspaceSlug } });

export const credentialStatus = (path: CheckConnectionData["path"]) =>
	checkConnectionOptions({ path });

export const connectionDetail = (path: ReadData["path"]) => readOptions({ path });
