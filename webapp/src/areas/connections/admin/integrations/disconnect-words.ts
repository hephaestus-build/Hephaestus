import type {
	DisconnectEffectsErasedSchema,
	DisconnectEffectsKeptSchema,
	DisconnectEffectsProviderStepSchema,
} from "@/api/schemas.gen";
import type { DisconnectEffects } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { andList, capitalise } from "@/lib/text";

import {
	disconnectSettings,
	type DisconnectTool,
	type DisconnectWords,
} from "@/areas/connections/lib/settings";

/** The API types these open enums as strings. Its named values type the records, so each one needs words. */
type ErasedCategory = (typeof DisconnectEffectsErasedSchema)["examples"][number];
type KeptCategory = (typeof DisconnectEffectsKeptSchema)["examples"][number];
type ProviderStep = (typeof DisconnectEffectsProviderStepSchema)["examples"][number];

type Words<TCategory extends string> = Readonly<
	Record<TCategory, (words: DisconnectWords) => string>
>;

const ERASED: Words<ErasedCategory> = {
	WORK: ({ scm }) => `Issues, ${scm?.change.many ?? "code changes"}, comments and commits`,
	REPOSITORIES: ({ scm }) => `Followed ${scm?.scope.many ?? "resources"} and who can read them`,
	TEAMS: ({ scm }) => `${scm?.teams ?? "Teams"} and memberships from this connection`,
	ACTIVITY: () => "Activity from this connection",
	MESSAGES: () => "Stored channel messages and threads",
	CHANNELS: () => "The list of monitored channels",
	DIRECT_MESSAGES: ({ name }) => `Questions asked in ${name} and their answers`,
	CONTEXT_PERMISSIONS: ({ name }) => `Permissions to use personal context in ${name}`,
	DOCUMENTS: () => "Mirrored documents",
	COLLECTIONS: () => "The list of mirrored collections",
	PRACTICE_RESULTS: ({ results }) => `Practice results about ${results}`,
	FEEDBACK: () => "Feedback from those results",
	// No record says which channel an answer used, so a Slack disconnect erases every answer that could have.
	ANSWERS: ({ answerSource, erasesAllPotentialAnswers }) =>
		erasesAllPotentialAnswers === true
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
	SHARED_WORK: () => "work that another connection or workspace also uses",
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
		(value) => definitionFor(registry, value, undefined)?.(disconnectSettings(tool)) ?? unknown,
	);
	return [...new Set(words)];
}

/** Without a list, or with the step for a person in it, nothing says that the token ends. */
export function stopsWords(tool: DisconnectTool, effects: DisconnectEffects | undefined): string {
	const { stops, stopsWithToken = stops } = disconnectSettings(tool);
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
