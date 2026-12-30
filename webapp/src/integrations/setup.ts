import type {
	CreateConnectionRequest,
	IntegrationCatalogEntry,
	ScopeWords,
	WorkNoun,
} from "@/api/types.gen";
import type { FileRouteTypes } from "@/routeTree.gen";
import type { LibraryAdapter } from "./define-integration";

export interface ScmSettings {
	kind: Extract<CreateConnectionRequest, { accessToken?: string }>["kind"];
	name: string;
	setup: string;
	tokenName: string;
	pathExample: string;
	change: WorkNoun;
	requestNumber: (number: number) => string;
	scope: ScopeWords;
	teams: string;
	organization: string;
	accountName: string;
	afterReconnect: string;
	keepsStoppedWork: boolean;
	checksExpiry: boolean;
}

/** A tool can have more than one way to disconnect. */
export type ScmDisconnectTool = "GITHUB_APP" | "GITHUB_TOKEN" | "GITLAB";
export type DisconnectTool = ScmDisconnectTool | "SLACK" | "OUTLINE";

export interface DisconnectWords {
	name: string;
	scm?: ScmSettings;
	alternative?: string;
	erasesAllPotentialAnswers?: boolean;
	/** What ends, besides the stored data. */
	stops: string;
	/** As `stops`, when the disconnect also revokes the access token at the provider. */
	stopsWithToken?: string;
	/** What a new connection starts again, what the admin does for it, and what stays lost. */
	again: string;
	/** What to do instead when only the credential is out of date. */
	instead?: string;
	/** What an answer in Hephaestus can have used. */
	answerSource: string;
	/** What stays at the provider. */
	content: string;
	/** What the erased practice results are about. */
	results: string;
	/** What a kept result about other work can quote. */
	quote?: string;
}

interface CredentialWords {
	credential: string;
	replace: string;
	webhookAccess: string;
	projectWebhooks?: true;
	refused?: { title: string; happened: string; repair: string };
}

interface WorkspaceCreation {
	description: string;
	to: Extract<FileRouteTypes["to"], `/workspaces/new/${string}`>;
}

export interface Setup {
	source: Pick<LibraryAdapter, "provider" | "name" | "mark" | "order">;
	creation?: WorkspaceCreation;
	connectLater?: boolean;
	scope: ScopeWords;
	select?: (scope: ScopeWords, name: string) => string;
	syncProgress?: boolean;
	credentials: CredentialWords;
	scm?: ScmSettings;
	installationUrl?: (entry: IntegrationCatalogEntry) => string | undefined;
	manualTokenRevocation?: string;
	scmDisconnect?: (entry: IntegrationCatalogEntry) => ScmDisconnectTool;
	disconnect?: Partial<Record<DisconnectTool, DisconnectWords>>;
}

const setups = Object.values(
	import.meta.glob<Setup>("./*/setup.ts", { eager: true, import: "setup" }),
).sort((a, b) => (a.source.order ?? Infinity) - (b.source.order ?? Infinity));
export const setupByProvider = new Map(setups.map((setup) => [setup.source.provider, setup]));
if (setupByProvider.size !== setups.length) {
	throw new Error("Duplicate setup provider");
}

export function workspaceCreation(available: readonly string[]) {
	return setups.flatMap(({ source, creation }) =>
		creation && available.includes(source.provider) ? [{ source, ...creation }] : [],
	);
}

export const connectLater = new Intl.ListFormat("en-GB", { type: "disjunction" }).format(
	setups.filter((setup) => setup.connectLater === true).map((setup) => setup.source.name),
);

interface SourceSettings {
	scope?: ScopeWords;
	select?: (name: string) => string;
	syncProgress?: boolean;
}

/** Get started has no catalog. Settings can also supply the connection's own scope words. */
export function workSourceSettings(provider: string, scope?: ScopeWords): SourceSettings {
	const setup = setupByProvider.get(provider);
	if (!setup) {
		return { scope };
	}
	const noun = scope ?? setup.scope;
	const { select } = setup;
	return {
		scope: noun,
		syncProgress: setup.syncProgress,
		select: select ? (name) => select(noun, name) : undefined,
	};
}
