import type { IdentityProviderView, LoginProviderProviderType } from "@/api/types.gen";
import { GitHubIcon, GitLabIcon, SlackIcon, OutlineIcon } from "@/components/icons/brand";
import type { Glyph } from "@/integrations/define-integration";
import { Mark as FigmaIcon } from "@/integrations/figma/components/Mark";
import { getProviderLabel } from "@/lib/provider/provider-labels";

const openIdScopes = "openid profile email";

interface LoginSettings {
	mark?: Glyph;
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
	["DEV", {}],
	["GITHUB", { mark: GitHubIcon }],
	[
		"GITLAB",
		{ mark: GitLabIcon, instance: { address: "origin", example: "https://gitlab.example.com" } },
	],
	[
		"OIDC",
		{
			instance: { address: "issuer", example: "https://login.example.org/realms/example" },
			scopes: openIdScopes,
		},
	],
	[
		"SLACK",
		{
			mark: SlackIcon,
			workspaceId: true,
			slackSettings: true,
			scopes: openIdScopes,
			rationale: "Ask Hephaestus questions in Slack.",
		},
	],
	["FIGMA", { mark: FigmaIcon, managed: true, pairingPriority: 1 }],
	[
		"OUTLINE",
		{
			instance: { address: "origin", example: "https://outline.example.com" },
			mark: OutlineIcon,
			documents: true,
			scopes: "read",
			rationale: "Match the documents you write to you.",
		},
	],
]);

export function loginProvider(type?: string | null) {
	const provider = type?.toUpperCase() ?? "";

	const registration = settings.get(provider);
	return {
		provider,
		server: undefined,
		connectionId: undefined,
		mark: registration?.mark,
		recognized: registration !== undefined,
		name: getProviderLabel(provider, "Another provider"),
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

export function signInChoice(provider: IdentityProviderView) {
	return { ...provider, mark: loginProvider(provider.providerType).mark };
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
