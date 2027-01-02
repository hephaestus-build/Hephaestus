import type { PeopleException } from "@/modules/context/entities/people/people-address";

/** The words for each thing that is not set up. They name the setup, never a fault of a person. */
export const EXCEPTION_TEXT: Record<
	PeopleException,
	{ label: string; next: string; show: string; none: string; unnamed: string }
> = {
	"accounts-without-member": {
		label: "Accounts without a member",
		next: "No member connected these accounts. Some can belong to people outside this workspace. To add a person, invite them, or ask the member to connect the account.",
		show: "Show these accounts",
		none: "There is no account without a member to show.",
		unnamed: "Unnamed account",
	},
	"members-without-account": {
		label: "Members with an account to connect",
		next: "An account in at least one tool of this workspace is not connected yet. A member connects their own account in the settings, where this instance offers sign-in with that tool.",
		show: "Show these members",
		none: "No member has an account left to connect.",
		unnamed: "Unnamed member",
	},
};

/**
 * What the strip above the list names. An account without a member can belong to somebody outside
 * the workspace, and the server does not tell those apart, so that group is a filter of the list only.
 */
export const STRIP_EXCEPTIONS = ["members-without-account"] as const satisfies PeopleException[];
