import type {
	DisconnectEffectsErasedSchema,
	DisconnectEffectsKeptSchema,
	DisconnectEffectsProviderStepSchema,
} from "@/api/schemas.gen";
import type { DisconnectEffects } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { andList, capitalise } from "@/lib/text";

/** GitHub is two of them: a disconnect removes the app, but only a person can revoke a token. */
export type DisconnectTool = "GITHUB_APP" | "GITHUB_TOKEN" | "GITLAB" | "SLACK" | "OUTLINE";

/** The API types these open enums as strings. Its named values type the records, so each one needs words. */
type ErasedCategory = (typeof DisconnectEffectsErasedSchema)["examples"][number];
type KeptCategory = (typeof DisconnectEffectsKeptSchema)["examples"][number];
type ProviderStep = (typeof DisconnectEffectsProviderStepSchema)["examples"][number];

interface ToolWords {
	name: string;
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
	name: "GitHub",
	answerSource: "this feedback",
	content: "repositories in GitHub with the feedback posted there",
	results: "this work",
};

export const TOOL_WORDS: Readonly<Record<DisconnectTool, ToolWords>> = {
	GITHUB_APP: {
		...GITHUB,
		stops: "Hephaestus stops syncing GitHub and removes its app installation from GitHub.",
		again:
			"Install the Hephaestus app on GitHub again. Hephaestus then syncs the work again. Erased results and feedback do not come back.",
	},
	GITHUB_TOKEN: {
		...GITHUB,
		stops: "Hephaestus stops syncing GitHub.",
		again:
			"Enter a new token and add each repository again. Hephaestus then syncs the work again. Erased results and feedback do not come back.",
	},
	GITLAB: {
		name: "GitLab",
		stops: "Hephaestus stops syncing GitLab.",
		stopsWithToken:
			"Hephaestus stops syncing GitLab. It also revokes its access token in GitLab, but not while silent mode is on. Everything else that uses a revoked token loses access.",
		again:
			"Hephaestus syncs the work again. If you used selected projects, select them again. Erased results and feedback do not come back.",
		answerSource: "this feedback",
		content: "projects in GitLab with the feedback posted there",
		results: "this work",
	},
	SLACK: {
		name: "Slack",
		stops: "Hephaestus stops reading and answering in Slack.",
		again: "Add and activate each channel again. Erased results and feedback do not come back.",
		instead: "To replace only the token, cancel and select Reconnect Slack.",
		answerSource: "these messages",
		content: "messages in Slack",
		results: "these threads",
		quote: "a message",
	},
	OUTLINE: {
		name: "Outline",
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

type Words<TCategory extends string> = Readonly<
	Record<TCategory, (words: ToolWords, tool: DisconnectTool) => string>
>;

const ERASED: Words<ErasedCategory> = {
	WORK: (_words, tool) =>
		`Issues, ${tool === "GITLAB" ? "merge" : "pull"} requests, comments and commits`,
	REPOSITORIES: (_words, tool) =>
		`Followed ${tool === "GITLAB" ? "projects" : "repositories"} and who can read them`,
	TEAMS: ({ name }) => `Teams and memberships from ${name}`,
	ACTIVITY: () => "The workspace’s activity history",
	MESSAGES: () => "Stored channel messages and threads",
	CHANNELS: () => "The list of monitored channels",
	DIRECT_MESSAGES: ({ name }) => `Questions asked in ${name} and their answers`,
	CONTEXT_PERMISSIONS: ({ name }) => `Permissions to use personal context in ${name}`,
	DOCUMENTS: () => "Mirrored documents",
	COLLECTIONS: () => "The list of mirrored collections",
	PRACTICE_RESULTS: ({ results }) => `Practice results about ${results}`,
	FEEDBACK: () => "Feedback from those results",
	// No record says which channel an answer used, so a Slack disconnect erases every answer that could have.
	ANSWERS: ({ answerSource }, tool) =>
		tool === "SLACK"
			? `Everyone’s answers from Hephaestus that could have used ${answerSource}. With the default retention, those go back up to 400 days.`
			: `Answers from Hephaestus that used ${answerSource}`,
};

/** Written to stand in one sentence. */
const KEPT: Words<KeptCategory> = {
	PROVIDER_CONTENT: ({ content }) => content,
	WORKSPACE: () => "this workspace with its members and practices",
	CONVERSATIONS: () => "other messages in conversations with Hephaestus",
	MESSAGE_CHOICES: () => "each person’s choice about their channel messages",
	CHANNEL_HISTORY: () => "the record of who activated or removed a channel",
	OTHER_RESULTS: ({ quote = "this data" }) =>
		`results and feedback about other work, also if they quote ${quote}`,
	REVIEW_RECORDS: () => "the record that a review ran",
	CONNECTION_HISTORY: () => "the history of this connection",
	SHARED_WORK: () => "work that another workspace also uses",
};

const AT_PROVIDER: Words<ProviderStep> = {
	REVOKE_ACCESS_TOKEN: () => "Revoke the access token yourself if nothing else uses it.",
	REVOKE_API_KEY: () => "Revoke the API key yourself.",
	REMOVE_APP: () => "Remove the Hephaestus app if no other workspace uses it.",
};

/** A value that this build has no words for still counts, once for each list. */
function wordsFor(
	registry: Words<string>,
	values: readonly string[],
	tool: DisconnectTool,
	unknown: string,
): string[] {
	const words = values.map(
		(value) => definitionFor(registry, value, undefined)?.(TOOL_WORDS[tool], tool) ?? unknown,
	);
	return [...new Set(words)];
}

/** Without a list, or with the step for a person in it, nothing says that the token ends. */
export function stopsWords(tool: DisconnectTool, effects: DisconnectEffects | undefined): string {
	const { stops, stopsWithToken = stops } = TOOL_WORDS[tool];
	return effects === undefined || effects.atProvider.includes("REVOKE_ACCESS_TOKEN")
		? stops
		: stopsWithToken;
}

export function disconnectWords(tool: DisconnectTool, effects: DisconnectEffects) {
	const kept = andList.format(wordsFor(KEPT, effects.kept, tool, "more than this page can name"));
	return {
		erased: wordsFor(
			ERASED,
			effects.erased,
			tool,
			"More data than this page can name. Reload the page to see the full list.",
		),
		kept: `${capitalise(kept)}.`,
		atProvider: wordsFor(
			AT_PROVIDER,
			effects.atProvider,
			tool,
			"Another step that this page cannot name. Reload the page to see it.",
		),
	};
}
