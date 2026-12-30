import type { IntegrationCatalogEntry, SlackMonitoredChannel } from "@/api/types.gen";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { selectedConnection } from "./live-connection";

import { providerGrammar } from "@/integrations/items/grammar";
import { workSourceSettings } from "@/integrations/setup";
import { address } from "@/lib/external-address";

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

const github = {
	kind: "GITHUB",
	name: setupSource("GITHUB").name,
	setup: "Choose which repositories the Hephaestus GitHub App can read.",
	tokenName: "personal access token",
	pathExample: "owner/name",
	change: { one: "pull request", many: "pull requests" },
	scope: connectionScope({ kind: "GITHUB" }),
	teams: "Teams",
	organization: "Organization",
	accountName: "account",
	afterReconnect: "Then add each repository to monitor again, and Hephaestus syncs its work again.",
	keepsStoppedWork: false,
	checksExpiry: false,
} as const;

const gitlab = {
	kind: "GITLAB",
	name: setupSource("GITLAB").name,
	setup: "Choose a GitLab group and the projects to monitor.",
	tokenName: "access token",
	pathExample: "group/subgroup/project",
	change: { one: "merge request", many: "merge requests" },
	scope: connectionScope({ kind: "GITLAB" }),
	teams: "Groups",
	organization: "Group",
	accountName: "group",
	afterReconnect:
		"Hephaestus syncs the work again. If you used selected projects, select them again after reconnecting.",
	keepsStoppedWork: true,
	checksExpiry: true,
} as const;

export type ScmSettings = typeof github | typeof gitlab;
export function scmSettings(provider: string | undefined) {
	if (provider === github.kind) {
		return github;
	}
	return provider === gitlab.kind ? gitlab : undefined;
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

const TOKEN = {
	credential: "token",
	replace: "Enter a new token on the tool’s page.",
	webhookAccess:
		"Give the token permission to manage webhooks. If the token already has the permission, ask your instance operator to check the server log.",
};

export const CONNECTION_WORDS = {
	GITHUB: { ...TOKEN, replace: "Enter a new token under Personal access token." },
	GITLAB: {
		projectWebhooks: true,
		credential: "token",
		replace: "Enter a new token under Access token.",
		webhookAccess:
			"Give the token the Owner role on the group, or the Maintainer role on its projects. If the token already has one of these roles, ask your instance operator to check the server log.",
	},
	SLACK: {
		...TOKEN,
		refused: {
			title: "Slack did not confirm this token",
			happened:
				"Until Slack accepts a token, Hephaestus does not use the Slack data of this workspace.",
			repair:
				"If someone removed the app in Slack, disconnect Slack. If not, allow the IP address of the Hephaestus server in the settings of the Slack app, or reconnect Slack.",
		},
	},
	OUTLINE: {
		credential: "API key",
		replace: "Enter a new key under Replace API key.",
		webhookAccess:
			"Check that the owner of the API key can manage webhooks in Outline. If they can, ask your instance operator to check the server log.",
	},
	FIGMA: TOKEN,
} as const;

const unknownCredential = {
	credential: "credential",
	replace: "Check the connection settings.",
	webhookAccess: "Check the webhook permissions for this connection.",
};

const credentials = new Map<string, (typeof CONNECTION_WORDS)[keyof typeof CONNECTION_WORDS]>(
	Object.entries(CONNECTION_WORDS),
);
export function connectionWords(provider: string) {
	return credentials.get(provider) ?? unknownCredential;
}

/** An installation ID alone cannot establish the administration URL. */
export function installationUrl(entry: IntegrationCatalogEntry | undefined) {
	return entry?.kind === "GITHUB" &&
		entry.managedAtProvider &&
		isAvailableReference(entry.reference)
		? address(entry.reference.url)?.href
		: undefined;
}

export function scmDisconnectTool(entry: IntegrationCatalogEntry) {
	if (entry.kind !== "GITHUB" && entry.kind !== "GITLAB") {
		return;
	}
	switch (entry.kind) {
		case "GITLAB": {
			return "GITLAB";
		}
		case "GITHUB": {
			return entry.managedAtProvider ? "GITHUB_APP" : "GITHUB_TOKEN";
		}
	}
}

export function needsManualTokenRevocation(kind: string, resourceType: string) {
	return kind === "GITLAB" && resourceType === "BOT_TOKEN";
}

/** Disconnecting GitHub removes the app, but only a person can revoke a personal access token. */
export type DisconnectTool = "GITHUB_APP" | "GITHUB_TOKEN" | "GITLAB" | "SLACK" | "OUTLINE";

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

const GITHUB = {
	name: github.name,
	scm: github,
	answerSource: "this feedback",
	content: "repositories in GitHub with the feedback posted there",
	results: "this work",
};

export const DISCONNECT_WORDS: Readonly<Record<DisconnectTool, DisconnectWords>> = {
	GITHUB_APP: {
		...GITHUB,
		alternative:
			"To change which repositories Hephaestus can read, change the app installation on GitHub instead.",
		stops: "Hephaestus stops syncing this account and removes this GitHub App installation.",
		again:
			"Install the Hephaestus app on GitHub again. Hephaestus then syncs the work again. Erased results and feedback do not come back.",
	},
	GITHUB_TOKEN: {
		...GITHUB,
		alternative: "To use a new token instead, replace the token above.",
		stops: "Hephaestus stops syncing this GitHub account.",
		again:
			"Enter a new token and add each repository again. Hephaestus then syncs the work again. Erased results and feedback do not come back.",
	},
	GITLAB: {
		name: gitlab.name,
		scm: gitlab,
		alternative: "To use a new token instead, replace the token above.",
		stops: "Hephaestus stops syncing this GitLab group.",
		stopsWithToken:
			"Hephaestus stops syncing this GitLab group. It also revokes its access token in GitLab, but not while silent mode is on. Everything else that uses a revoked token loses access.",
		again:
			"Hephaestus syncs the work again. If you used selected projects, select them again. Erased results and feedback do not come back.",
		answerSource: "this feedback",
		content: "projects in GitLab with the feedback posted there",
		results: "this work",
	},
	SLACK: {
		name: setupSource("SLACK").name,
		erasesAllPotentialAnswers: true,
		stops: "Hephaestus stops reading and answering in Slack.",
		again: "Add and activate each channel again. Erased results and feedback do not come back.",
		instead: "To replace only the token, cancel and select Reconnect Slack.",
		answerSource: "these messages",
		content: "messages in Slack",
		results: "these threads",
		quote: "a message",
	},
	OUTLINE: {
		name: setupSource("OUTLINE").name,
		stops: "Hephaestus stops syncing Outline.",
		again:
			"Add each collection again to mirror its documents. Erased results and feedback do not come back.",
		instead: "To use a new API key, cancel and use Replace API key.",
		answerSource: "these documents",
		content: "documents in Outline",
		results: "these documents",
		quote: "a document",
	},
};
