import type { IdentityProviderView, LoginProviderProviderType } from "@/api/types.gen";
import type { Glyph } from "@/components/patterns/status/status-def";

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

interface SignInProviders {
	byType: ReadonlyMap<string, LoginSettings>;
	choices: readonly { value: LoginProviderProviderType; label: string }[];
	initial: LoginProviderProviderType;
}

let installed: SignInProviders | undefined;

/** The app gives the declarations once, before it draws a page. An account does not know the tools. */
export function installLoginProviders(declarations: readonly LoginSettings[]) {
	const byType = new Map(declarations.map((login) => [login.type, login]));
	if (byType.size !== declarations.length) {
		throw new Error("Duplicate sign-in provider");
	}
	const choices = declarations
		.flatMap(({ type, name, choice }) =>
			choice ? [{ value: type, ...choice, label: choice.label ?? name }] : [],
		)
		.sort((a, b) => a.order - b.order);
	const initial = choices.find((choice) => choice.initial === true);
	if (!initial) {
		throw new Error("Missing initial sign-in provider");
	}
	installed = {
		byType,
		choices: choices.map(({ value, label }) => ({ value, label })),
		initial: initial.value,
	};
}

function signInProviders() {
	if (installed === undefined) {
		throw new Error("No sign-in providers are installed");
	}
	return installed;
}

export function loginProvider(type?: string | null) {
	const provider = type?.toUpperCase() ?? "";

	const registration = signInProviders().byType.get(provider);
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

/** The type that a new provider starts with. An edit always keeps the recorded type. */
export function initialLoginProvider() {
	return signInProviders().initial;
}

export function loginProviderChoices() {
	return signInProviders().choices;
}
