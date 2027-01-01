import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { selectedConnection } from "@/areas/context/connections/lib/live-connection";

import {
	type DisconnectedConnection,
	type ScmSettings,
	workSourceSettings,
	setupByProvider,
} from "@/domain/integrations/setup";

export type {
	DisconnectedConnection,
	DisconnectWords,
	ScmSettings,
} from "@/domain/integrations/setup";

export function scmSettings(provider: string | undefined) {
	return provider === undefined ? undefined : setupByProvider.get(provider)?.scm;
}

/** An offer and a connected account can have the same kind. Only the account has an ID. */
export function scmOffer(entry: IntegrationCatalogEntry) {
	return entry.connectionId === undefined &&
		entry.connectionState === undefined &&
		entry.nextAction === "CONNECT" &&
		entry.noActionReason === undefined
		? scmSettings(entry.kind)
		: undefined;
}

export function selectedScmOffer(
	catalog: readonly IntegrationCatalogEntry[] | undefined,
	kind: ScmSettings["kind"],
) {
	return selectedConnection(catalog, undefined, (row) => scmOffer(row)?.kind === kind);
}

export type SyncSource = Pick<IntegrationCatalogEntry, "scope" | "kind">;
export function connectionScope(entry: SyncSource | undefined) {
	return (
		(entry && workSourceSettings(entry.kind, entry.scope).scope) ?? {
			one: "resource",
			many: "resources",
		}
	);
}

const unknownCredential = {
	credential: "credential",
	replace: "Check the connection settings.",
	webhookAccess: "Check the webhook permissions for this connection.",
};

export function connectionWords(provider: string) {
	return setupByProvider.get(provider)?.credentials ?? unknownCredential;
}

export function installationUrl(entry: IntegrationCatalogEntry | undefined) {
	return entry && setupByProvider.get(entry.kind)?.installationUrl?.(entry);
}

export function needsManualTokenRevocation(kind: string, resourceType: string) {
	return setupByProvider.get(kind)?.manualTokenRevocation === resourceType;
}

export function disconnectSettings(connection: DisconnectedConnection) {
	const words = setupByProvider.get(connection.kind)?.disconnect?.(connection);
	if (!words) {
		throw new Error("Missing disconnect instructions");
	}
	return words;
}
