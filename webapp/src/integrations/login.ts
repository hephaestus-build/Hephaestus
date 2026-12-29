import type { LoginProviderProviderType } from "@/api/types.gen";
import { providerGrammar } from "@/integrations/items/grammar";

const grammar = providerGrammar({ kinds: [] });
const openIdScopes = "openid profile email";

interface LoginSettings {
	name?: string;
	instance?: { address: "issuer" | "origin"; example: string };
	workspaceId?: boolean;
	documents?: boolean;
	managed?: boolean;
	scopes?: string;
	rationale?: string;
	pairingPriority?: number;
	slackSettings?: boolean;
}

/** Sign-in registrations are independent of the tools a workspace connects. */
const settings = new Map<string, LoginSettings>([
	["DEV", { name: "Dev sign-in" }],
	["GITHUB", {}],
	["GITLAB", { instance: { address: "origin", example: "https://gitlab.example.com" } }],
	[
		"OIDC",
		{
			name: "Single sign-on",
			instance: { address: "issuer", example: "https://login.example.org/realms/example" },
			scopes: openIdScopes,
		},
	],
	[
		"SLACK",
		{
			workspaceId: true,
			slackSettings: true,
			scopes: openIdScopes,
			rationale: "Ask Hephaestus questions in Slack.",
		},
	],
	["FIGMA", { managed: true, pairingPriority: 1 }],
	[
		"OUTLINE",
		{
			instance: { address: "origin", example: "https://outline.example.com" },
			documents: true,
			scopes: "read",
			rationale: "Match the documents you write to you.",
		},
	],
]);

export function loginProvider(type?: string | null) {
	const provider = type?.toUpperCase() ?? "";
	const source = grammar.source({ provider });
	const registration = settings.get(provider);
	return {
		...source,
		recognized: registration !== undefined,
		name: registration ? (registration.name ?? source.name) : "Another provider",
		perInstance: registration?.instance !== undefined,
		baseUrl: registration?.instance?.example,
		issuer: registration?.instance?.address === "issuer",
		workspaceId: registration?.workspaceId === true,
		documents: registration?.documents === true,
		managed: registration?.managed === true,
		pairingPriority: registration?.pairingPriority ?? 0,
		slackSettings: registration?.slackSettings === true,
		scopes: registration?.scopes,
		rationale: registration?.rationale,
	};
}

/** Initial selection for a new registration. An edit always keeps the recorded type. */
export const initialLoginProvider = "GITLAB";
export const loginProviderChoices = [
	{ value: "GITHUB", label: loginProvider("GITHUB").name },
	{ value: "GITLAB", label: "GitLab / self-hosted GitLab" },
	{ value: "OIDC", label: "OpenID Connect (single sign-on)" },
	{ value: "SLACK", label: "Slack (connect only)" },
	{ value: "FIGMA", label: loginProvider("FIGMA").name },
	{ value: "OUTLINE", label: "Outline (connect only)" },
] satisfies { value: LoginProviderProviderType; label: string }[];
