import type { ComponentType } from "react";
import type {
	CreateConnectionRequest,
	ProviderResourceCleanup,
	IntegrationCatalogEntry,
	ScopeWords,
	WorkNoun,
} from "@/api/types.gen";
import type { KnownItemKind } from "@/domain/items/item-kinds";
import { andList } from "@/lib/text";
import type { LibraryAdapter } from "./contract/define-integration";

export interface ScmSettings {
	kind: Extract<CreateConnectionRequest, { accessToken?: string }>["kind"];
	name: string;
	setup: string;
	tokenName: string;
	pathExample: string;
	changeKind: KnownItemKind;
	scopeKind: KnownItemKind;
	change: WorkNoun;
	/** Other work that only this tool has, such as "Discussions". */
	otherWork?: readonly string[];
	requestNumber: (number: number) => string;
	scope: ScopeWords;
	teams: string;
	organization: string;
	/** Who becomes a workspace admin through the connection that also gives roles. */
	admins: string;
	accountName: string;
	afterReconnect: string;
	checksExpiry: boolean;
}

/** What decides the words of a disconnect: the tool, and if the tool itself holds the connection, as an installed app does. */
export type DisconnectedConnection = Pick<IntegrationCatalogEntry, "kind"> &
	Partial<Pick<IntegrationCatalogEntry, "managedAtProvider">>;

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
	/** What the erased Checks and Findings are about. */
	results: string;
	/** What a kept Check or Finding about other work can quote. */
	quote?: string;
}

interface CredentialWords {
	credential: string;
	replace: string;
	webhookAccess: string;
	projectWebhooks?: true;
	refused?: { title: string; happened: string; repair: string };
}

export interface Setup {
	source: Pick<LibraryAdapter, "provider" | "name" | "mark" | "order">;
	/** The button that connects one more, and the rest of its name for a reader who does not see the heading: "Add organization", "to GitHub". Absent when the tool is not connected on Integrations. */
	add?: { label: string; rest: string };
	/** What a workspace gets from a connection, for the list before one exists. */
	offers: string;
	scope: ScopeWords;
	select?: (scope: ScopeWords, name: string) => string;
	/** Convert a link or an ID from the form to a scope and back. */
	scopeInput?: {
		parse: (value: string) => string | undefined;
		format: (scope: string) => string;
	};
	scopeIcon?: ComponentType<{ name: string }>;
	syncProgress?: boolean;
	credentials: CredentialWords;
	scm?: ScmSettings;
	installationUrl?: (entry: IntegrationCatalogEntry) => string | undefined;
	sharedConversation: string;
	reviewChange?: string;
	connectionFailures?: readonly [string, string][];
	manualTokenRevocation?: {
		resourceType: ProviderResourceCleanup["resourceType"];
		states: Record<Exclude<ProviderResourceCleanup["state"], "REGISTERING">, string>;
	};
	/** What the deletion of a workspace leaves at the tool, and when it revokes the credential there. */
	deletion?: { keeps: string; revokes?: string };
	/** The words of a disconnect. A tool with more than one way to connect says which way this connection has. */
	disconnect?: (connection: DisconnectedConnection) => DisconnectWords;
}

const setups = Object.values(
	import.meta.glob<Setup>("../../integrations/*/setup.ts", { eager: true, import: "setup" }),
).sort((a, b) => (a.source.order ?? Infinity) - (b.source.order ?? Infinity));
export const setupByProvider = new Map(setups.map((setup) => [setup.source.provider, setup]));
if (setupByProvider.size !== setups.length) {
	throw new Error("Duplicate setup provider");
}

export function setupForName(name: string) {
	const setup = setups.find(({ source }) => source.name === name);
	if (!setup) {
		throw new Error(`Missing setup for ${name}`);
	}
	return setup;
}

/** What the deletion of a workspace leaves at each tool, and the sentences about what it revokes. */
export function workspaceDeletion() {
	const deletions = setups.flatMap(({ deletion }) => deletion ?? []);
	return {
		keeps: deletions.map(({ keeps }) => keeps),
		revokes: deletions.flatMap(({ revokes }) => revokes ?? []),
	};
}

/** The work that only one code host has, with its name: "GitHub Discussions and Projects". */
export function otherCodeHostWork() {
	return andList.format(
		setups.flatMap(({ scm }) =>
			scm?.otherWork ? [`${scm.name} ${andList.format(scm.otherWork)}`] : [],
		),
	);
}

interface SourceSettings {
	scope?: ScopeWords;
	select?: (name: string) => string;
	syncProgress?: boolean;
}

/** Settings can also supply the connection's own scope words. */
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
