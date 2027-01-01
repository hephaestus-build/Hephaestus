import type { IdentityProviderView, LoginProviderProviderType } from "@/api/types.gen";
import type { Glyph } from "./contract/define-integration";

export type LoginSettings = (
	| {
			type: LoginProviderProviderType;
			choice: { order: number; label?: string; initial?: boolean };
	  }
	| { type: string; choice?: never }
) & {
	name: string;
	mark?: Glyph;
	instance?: { address: "issuer" | "origin"; example: string; initial?: string };
	workspaceId?: boolean;
	documents?: boolean;
	managed?: boolean;
	scopes?: string;
	rationale?: string;
	pairingPriority?: number;
	slackSettings?: boolean;
};

/** Sign-in registrations are independent of the tools a workspace connects. */
const registrations = Object.values(
	import.meta.glob<LoginSettings>("../../integrations/*/login.ts", {
		eager: true,
		import: "login",
	}),
);
const settings = new Map<string, LoginSettings>(registrations.map((login) => [login.type, login]));
if (settings.size !== registrations.length) {
	throw new Error("Duplicate sign-in provider");
}

export function loginProvider(type?: string | null) {
	const provider = type?.toUpperCase() ?? "";

	const registration = settings.get(provider);
	return {
		provider,
		server: undefined,
		connectionId: undefined,
		mark: registration?.mark,
		recognized: registration !== undefined,
		name: registration?.name ?? "Another provider",
		perInstance: registration?.instance !== undefined,
		baseUrl: registration?.instance?.example,
		initialUrl: registration?.instance?.initial,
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

const choices = registrations
	.flatMap(({ type, name, choice }) =>
		choice ? [{ value: type, ...choice, label: choice.label ?? name }] : [],
	)
	.sort((a, b) => a.order - b.order);

/** An edit always keeps the recorded type. */
function initialChoice() {
	const initial = choices.find((choice) => choice.initial === true);
	if (!initial) {
		throw new Error("Missing initial sign-in provider");
	}
	return initial.value;
}
export const initialLoginProvider = initialChoice();
export const loginProviderChoices = choices.map(({ value, label }) => ({ value, label }));
