import type {
	IdentityProviderView,
	InstalledClientKind,
	LoginProviderProviderType,
} from "@/api/types.gen";
import type { Glyph } from "@/components/patterns/status/status-def";

export type LoginSettings = (
	| {
			type: LoginProviderProviderType;
			choice: {
				order: number;
				label?: string;
				initial?: boolean;
				/** An organization can name its first administrator by an account at this provider. */
				firstAdministrator?: boolean;
			};
	  }
	| { type: string; choice?: never }
) & {
	name: string;
	mark?: Glyph;
	instance?: { address: "issuer" | "origin"; example: string; initial?: string };
	workspaceId?: boolean;
	/** What an administrator registers at the provider. The redirect URI of the provider follows it. */
	setup?: string;
	/** The client that people install in the tool and that signs in on its own. */
	installedClient?: { kind: InstalledClientKind; name: string };
	managed?: boolean;
	scopes?: string;
	rationale?: string;
	/** What the tool still stores about a person who disconnects their account, and how to prevent it. */
	staysAfterDisconnect?: string;
	pairingPriority?: number;
	slackSettings?: boolean;
};

interface SignInProviders {
	byType: ReadonlyMap<string, LoginSettings>;
	choices: readonly {
		value: LoginProviderProviderType;
		label: string;
		firstAdministrator: boolean;
	}[];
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
		choices: choices.map(({ value, label, firstAdministrator = false }) => ({
			value,
			label,
			firstAdministrator,
		})),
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
		setup: registration?.setup,
		managed: registration?.managed === true,
		pairingPriority: registration?.pairingPriority ?? 0,
		slackSettings: registration?.slackSettings === true,
		scopes: registration?.scopes,
		rationale: registration?.rationale,
		staysAfterDisconnect: registration?.staysAfterDisconnect,
	};
}

/** How a person recognizes a client that they installed, by the kind that the server recorded. */
export function installedClientName(kind: InstalledClientKind) {
	if (kind === "BROWSER_EXTENSION") {
		return "Browser extension";
	}
	if (kind === "MCP_CLIENT") {
		return "MCP client";
	}
	const declared = [...signInProviders().byType.values()].find(
		({ installedClient }) => installedClient?.kind === kind,
	);
	return declared?.installedClient?.name ?? "Another client";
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
