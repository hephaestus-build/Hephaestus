import type { ReactNode } from "react";

import type {
	ConnectionProblemActionSchema,
	ConnectionProblemTypeSchema,
	IntegrationKindSchema,
} from "@/api/schemas.gen";
import type { ConnectionProblem, IntegrationKind } from "@/api/types.gen";
import { DocLink } from "@/components/patterns/details/DocLink";
import { definitionFor } from "@/components/patterns/status/status-def";
import { andList } from "@/lib/text";

type ProblemType = (typeof ConnectionProblemTypeSchema)["examples"][number];
type ProblemAction = (typeof ConnectionProblemActionSchema)["examples"][number];
type Tool = (typeof IntegrationKindSchema)["examples"][number];

interface ToolWords {
	/** What an admin stores to connect the tool. */
	credential: string;
	/** Where the tool's page takes a new credential. */
	replace: string;
	/** What a refused credential means, for a tool whose answer can be unknown. */
	refused?: ProblemCopy;
	/** What lets Hephaestus register its webhooks. */
	webhookAccess: string;
}

interface NamedTool extends ToolWords {
	name: string;
}

interface ProblemCopy {
	title: string;
	happened: string;
	/** How to repair it, when the words of the action are not enough. */
	repair?: string;
	/** What the operator does, when no admin can repair it. It replaces every other repair text. */
	operatorRepair?: ReactNode;
	/** What to know once the repair is done, or the other way to repair it. */
	afterwards?: ReactNode;
}

const TOKEN: ToolWords = {
	credential: "token",
	replace: "Enter a new token on the tool’s page.",
	webhookAccess:
		"Give the token permission to manage webhooks. If the token already has the permission, ask your instance operator to check the server log.",
};

export const TOOL_WORDS = {
	GITHUB: { ...TOKEN, replace: "Enter a new token under Personal access token." },
	GITLAB: {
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
} as const satisfies Record<Tool, ToolWords>;

/** `projects` names the projects that have the problem. Without it, the whole connection has it. */
type DescribeProblem = (tool: NamedTool, projects?: string[]) => ProblemCopy;

const RETRIED_WEBHOOK =
	"Hephaestus tries again at least once an hour. When the webhook works, a sync starts by itself.";

const NAMED_PROJECTS = 3;

/** "the webhooks of 2 projects: acme/api and acme/web". The list is empty while no project of the report is monitored any more. */
function webhooksOf(projects: string[]) {
	if (projects.length === 0) {
		return "the webhooks of some projects";
	}
	const named = projects.slice(0, NAMED_PROJECTS);
	const more = projects.length - named.length;
	const webhooks =
		projects.length === 1
			? "the webhook of 1 project"
			: `the webhooks of ${projects.length} projects`;
	return `${webhooks}: ${andList.format(more > 0 ? [...named, `${more} more`] : named)}`;
}

export const PROBLEM_COPY = {
	CREDENTIAL_UNREADABLE: ({ name, credential }) => ({
		title: `The stored ${credential} cannot be read`,
		happened: `This server’s current keys cannot decrypt the stored ${name} ${credential}. That usually happens after a key change or after you restore the database under another key. Nothing that needs the ${credential} can run.`,
		operatorRepair: (
			<>
				Ask your instance operator to{" "}
				<DocLink doc="unreadableCredential">
					restore the key that encrypted the {credential}
				</DocLink>
				.
			</>
		),
		afterwards: (
			<>
				If the key was changed by mistake, ask your instance operator to{" "}
				<DocLink doc="unreadableCredential">
					restore the key that encrypted the {credential}
				</DocLink>
				.
			</>
		),
	}),
	PROVIDER_SUSPENDED: ({ name }) => ({
		title: `The app is suspended in ${name}`,
		happened: `Nothing syncs from ${name} while the app is suspended.`,
	}),
	PROVIDER_REFUSED: ({ name }) => ({
		title: `${name} refuses the Hephaestus app`,
		happened: `Nothing new syncs from ${name} while it refuses the app. Your synced work stays.`,
		repair: `In ${name}, check that the organization or account allows the app and the IP address of the Hephaestus server. If it allows both, ask your instance operator to check the server log.`,
	}),
	CREDENTIAL_REFUSED: ({ name, credential, refused }) =>
		refused ?? {
			title: `${name} no longer accepts this ${credential}`,
			happened: `Nothing syncs from ${name} while it refuses the ${credential}. Your synced work stays.`,
		},
	CREDENTIAL_SHARED: ({ name, credential, replace }) => ({
		title: `Another workspace uses the same ${credential}`,
		happened: `Hephaestus does not renew a shared ${credential}, because that would end it for the other workspace. Syncing continues until the ${credential} expires.`,
		repair: `Create a separate ${credential} for this workspace in ${name}. ${replace}`,
	}),
	CREDENTIAL_EXPIRING: ({ name, credential }) => ({
		title: `The ${name} ${credential} is about to expire`,
		happened: `Hephaestus could not renew it, so syncing stops when the ${credential} expires.`,
	}),
	WEBHOOK_UNAVAILABLE: ({ name }, projects) =>
		projects
			? {
					title: `New work in ${projects.length === 1 ? "1 project" : "some projects"} shows only after a sync`,
					happened: `Hephaestus could not confirm ${webhooksOf(projects)}. Changes there may show only after the scheduled sync or Sync now.`,
					repair: `Give the token the Maintainer role on ${projects.length === 1 ? "this project, or stop monitoring it" : "these projects, or stop monitoring them"}. If the token already has the role, ask your instance operator to check the server log.`,
					afterwards: RETRIED_WEBHOOK,
				}
			: {
					title: "New work shows only after a sync",
					happened: `Hephaestus could not confirm its webhook in ${name}, so changes may show only after the scheduled sync or Sync now.`,
					afterwards: RETRIED_WEBHOOK,
				},
	WEBHOOK_AT_OTHER_ADDRESS: ({ name }) => ({
		title: "New work shows only after a sync",
		happened: `The webhook in ${name} sends its events to another address of Hephaestus, so Hephaestus does not change or replace it.`,
		repair: `If Hephaestus moved to this address, ask an instance admin to confirm the move. If it did not move and no other Hephaestus uses the webhook, delete it in ${name}.`,
	}),
	WEBHOOK_CONNECTION_ERROR: ({ name }) => ({
		title: `${name} reported a failed webhook delivery`,
		happened: `${name} could not complete the request to Hephaestus, so changes may show only after a sync. The webhook address or its certificate chain can be the cause.`,
		afterwards: `Then test the webhook again in ${name}.`,
	}),
	WEBHOOK_HTTP_ERROR: ({ name }) => ({
		title: `${name} reported a failed webhook delivery`,
		happened: `Hephaestus answered the webhook with an error status, so changes may show only after a sync. The latest webhook event in ${name} shows the status.`,
		afterwards: `Then test the webhook again in ${name}.`,
	}),
} as const satisfies Record<ProblemType, DescribeProblem>;

export const REPAIR_COPY = {
	REPLACE_TOKEN: ({ replace }) => replace,
	RECONNECT: ({ name, credential }) => `Reconnect ${name} to get a new ${credential}.`,
	RESTORE_AT_PROVIDER: ({ name }) => `Unsuspend the app in ${name}.`,
	GRANT_WEBHOOK_ACCESS: ({ webhookAccess }) => webhookAccess,
	ASK_OPERATOR: () => "Ask your instance operator to fix it.",
} as const satisfies Record<ProblemAction, (tool: NamedTool) => string>;

const unknownProblem = ({ name }: NamedTool): ProblemCopy => ({
	title: `${name} needs attention`,
	happened: "We could not identify the connection problem. Reload the page for details.",
});

/** What an admin reads about a problem. A newer server can name a type, action or tool that this build does not know. */
export function connectionProblemCopy(
	problem: ConnectionProblem,
	kind: IntegrationKind,
	name: string,
	notEnabled = false,
) {
	const tool = { name, ...definitionFor(TOOL_WORDS, kind, TOKEN) };
	const describe = definitionFor<DescribeProblem, typeof unknownProblem>(
		PROBLEM_COPY,
		problem.type,
		unknownProblem,
	);
	const { operatorRepair, ...copy } = describe(tool, problem.projects);
	if (notEnabled) {
		return {
			...copy,
			repair: `The connection can be repaired after ${name} is enabled on this instance.`,
			afterwards: undefined,
		};
	}
	const repair = definitionFor(REPAIR_COPY, problem.action, REPAIR_COPY.ASK_OPERATOR);
	if (repair === REPAIR_COPY.ASK_OPERATOR && operatorRepair !== undefined) {
		return { ...copy, repair: operatorRepair, afterwards: undefined };
	}
	return { repair: repair(tool), ...copy };
}

/** The label of the link from a card to the page that has the control for the repair. */
export function repairLinkLabel(
	problem: ConnectionProblem | undefined,
	kind: IntegrationKind,
	name: string,
) {
	if (problem?.action === "REPLACE_TOKEN") {
		return `Replace ${definitionFor(TOOL_WORDS, kind, TOKEN).credential}`;
	}
	return problem?.action === "RECONNECT" ? `Reconnect ${name}` : undefined;
}
