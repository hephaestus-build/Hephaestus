import type { PeopleException } from "./people-address";

/** The words for each thing that is not set up. They name the setup, never a fault of a person. */
export const EXCEPTION_TEXT: Record<
	PeopleException,
	{ label: string; next: string; show: string; none: string; unnamed: string }
> = {
	"accounts-without-member": {
		label: "Accounts without a member",
		next: "No member connected these accounts. Invite the person, or ask the member to connect the account.",
		show: "Show these accounts",
		none: "There is no account without a member to show.",
		unnamed: "Unnamed account",
	},
	"members-without-account": {
		label: "Members without an account",
		next: "These members have not connected an account in every tool of this workspace. Each member connects their own accounts in the settings.",
		show: "Show these members",
		none: "There is no member without an account to show.",
		unnamed: "Unnamed member",
	},
};
