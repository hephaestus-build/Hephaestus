import type { IntegrationCatalogEntry, SlackMonitoredChannel } from "@/api/types.gen";
import { selectedConnection } from "@/areas/connections/lib/live-connection";
import { isVisibleReference } from "@/lib/item-reference";

import { providerGrammar } from "@/integrations/items/grammar";
import {
	type ScmSettings,
	workSourceSettings,
	setupByProvider,
	type DisconnectTool,
} from "@/integrations/setup";

export type {
	DisconnectTool,
	DisconnectWords,
	ScmSettings,
	ScmDisconnectTool,
} from "@/integrations/setup";

const grammar = providerGrammar({ kinds: [] });

/** Setup and instance records can identify a tool without identifying a connection. */
export function setupSource(provider: string) {
	return grammar.source({ provider });
}

/** Slack accepts a channel name without the #. A channel ID has no name to send. */
export function slackRegistrationName({ reference }: SlackMonitoredChannel) {
	if (!isVisibleReference(reference)) {
		return;
	}
	const label = reference.nativeLabel;
	return label?.startsWith("#") === true && label.length > 1 ? label.slice(1) : undefined;
}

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

export function scmDisconnectTool(entry: IntegrationCatalogEntry) {
	return setupByProvider.get(entry.kind)?.scmDisconnect?.(entry);
}

export function needsManualTokenRevocation(kind: string, resourceType: string) {
	return setupByProvider.get(kind)?.manualTokenRevocation === resourceType;
}

const instructions = [...setupByProvider.values()].flatMap(({ disconnect }) =>
	disconnect ? Object.entries(disconnect) : [],
);
const disconnectByTool = new Map(instructions);
if (disconnectByTool.size !== instructions.length) {
	throw new Error("Duplicate disconnect instructions");
}

export function disconnectSettings(tool: DisconnectTool) {
	const words = disconnectByTool.get(tool);
	if (!words) {
		throw new Error("Missing disconnect instructions");
	}
	return words;
}
