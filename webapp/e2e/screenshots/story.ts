/**
 * The one invented story that the screenshots tell: the same people, work and feedback on every page.
 * An area that needs more answers than `workspace.ts` gives adds them in its screenshot fixture, from these
 * facts, which it imports as `#screenshot-story`. Its handlers go before the ones of `workspace.ts`, because the first match answers.
 */
import type { ItemRef } from "@/api/types.gen";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import type { Wire } from "@/lib/dates";

/** Every screen is captured at this moment, so relative times read the same in every run. */
export const NOW = new Date("2026-10-20T09:30:00Z");
export const minutesAgo = (minutes: number) => new Date(NOW.getTime() - minutes * 60_000);
export const daysAgo = (days: number) => minutesAgo(days * 24 * 60).toISOString();

export const WORKSPACE = "orbit";

const telemetryService = "orbit-labs/telemetry-service";
const dashboard = "orbit-labs/dashboard";

function pullRequest(number: number, title: string, repository = telemetryService): Wire<ItemRef> {
	return {
		id: `pr-${number}`,
		kind: ITEM_KIND.pullRequest,
		reference: {
			availability: "AVAILABLE",
			id: `pr-${number}`,
			kind: ITEM_KIND.pullRequest,
			path: repository,
			nativeLabel: `#${number}`,
			origin: { provider: "GITHUB", name: "GitHub", sourceKey: "GITHUB/cloud" },
			noun: { one: "pull request", many: "pull requests" },
			title,
			url: `https://github.com/${repository}/pull/${number}`,
		},
	};
}

function issue(number: number, title: string, repository = telemetryService): Wire<ItemRef> {
	return {
		id: `issue-${number}`,
		kind: ITEM_KIND.issue,
		reference: {
			availability: "AVAILABLE",
			id: `issue-${number}`,
			kind: ITEM_KIND.issue,
			path: repository,
			nativeLabel: `#${number}`,
			origin: { provider: "GITHUB", name: "GitHub", sourceKey: "GITHUB/cloud" },
			noun: { one: "issue", many: "issues" },
			title,
			url: `https://github.com/${repository}/issues/${number}`,
		},
	};
}

/** Documents, conversations and boards have no number: their label is their name. */
function document(id: string, title: string, container: string): Wire<ItemRef> {
	return {
		id: `document-${id}`,
		kind: ITEM_KIND.document,
		reference: {
			availability: "AVAILABLE",
			id: `document-${id}`,
			kind: ITEM_KIND.document,
			path: container,
			nativeLabel: title,
			origin: { provider: "OUTLINE", name: "Outline", sourceKey: "OUTLINE/cloud" },
			noun: { one: "document", many: "documents" },
			title,
			url: `https://outline.example.com/doc/${id}`,
		},
	};
}

function conversation(id: string, title: string, channel: string): Wire<ItemRef> {
	return {
		id: `conversation-${id}`,
		kind: ITEM_KIND.thread,
		reference: {
			availability: "AVAILABLE",
			id: `conversation-${id}`,
			kind: ITEM_KIND.thread,
			path: channel,
			nativeLabel: "Conversation",
			origin: { provider: "SLACK", name: "Slack", sourceKey: "SLACK/cloud" },
			noun: { one: "thread", many: "threads" },
			title,
			url: `https://slack.example.com/archives/${id}`,
		},
	};
}

function board(id: string, title: string, team: string): Wire<ItemRef> {
	return {
		id: `board-${id}`,
		kind: ITEM_KIND.board,
		reference: {
			availability: "AVAILABLE",
			id: `board-${id}`,
			kind: ITEM_KIND.board,
			path: team,
			nativeLabel: title,
			origin: { provider: "FIGMA", name: "Figma", sourceKey: "FIGMA/cloud" },
			noun: { one: "board", many: "boards" },
			title,
			url: `https://figma.example.com/board/${id}`,
		},
	};
}

export const story = {
	workspaces: {
		orbit: { slug: WORKSPACE, name: "Orbit Labs" },
		harbour: { slug: "harbour", name: "Harbour Course" },
		nightwatch: { slug: "nightwatch", name: "Night Watch" },
		/** A design course: its only work is boards. */
		studio: { slug: "studio", name: "Studio Course" },
		/** A thesis seminar: its only work is documents. */
		seminar: { slug: "seminar", name: "Thesis Seminar" },
	},
	repositories: [telemetryService, dashboard],
	people: {
		/** The student whose own pages the screens show. */
		alex: { id: 7, login: "alex-rivera", name: "Alex Rivera" },
		/** The lecturer, who owns Orbit Labs. */
		theo: { id: 8, login: "theo-marsh", name: "Theo Marsh" },
		/** The operator of the server, who is not a member of Orbit Labs. */
		ines: { id: 9, login: "ines-okafor", name: "Ines Okafor" },
		mina: { id: 10, login: "mina-sato", name: "Mina Sato" },
		jonas: { id: 11, login: "jonas-weber", name: "Jonas Weber" },
		priya: { id: 12, login: "priya-nair", name: "Priya Nair" },
		sam: { id: 13, login: "sam-lindqvist", name: "Sam Lindqvist" },
		lea: { id: 14, login: "lea-brandt", name: "Lea Brandt" },
	},
	teams: [
		{ id: 21, name: "Telemetry", people: ["alex", "mina", "jonas"] },
		{ id: 22, name: "Dashboard", people: ["priya", "sam", "lea"] },
	],
	/** Alex's pull requests. */
	work: {
		retries: pullRequest(214, "Retry the ingest client with backoff"),
		paging: pullRequest(219, "Page the dashboard query", dashboard),
		metrics: pullRequest(223, "Export queue depth as a metric"),
		cache: pullRequest(226, "Expire cached tenant lookups"),
	},
	/** Work of the other kinds in Orbit Labs. */
	otherWork: {
		timeouts: issue(208, "Ingest stops after a provider timeout"),
		exports: issue(216, "Let lecturers export a week of samples", dashboard),
		decision: document("queue-decision", "Why the ingest queue has a limit", "Decisions"),
		handbook: document("on-call", "What to do when imports stall", "Handbook"),
		question: conversation("C01-1", "Which retry limit do we use for imports?", "#engineering"),
		status: conversation("C02-4", "Dashboard release: what is still open", "#help-with-reviews"),
		journey: board("student-journey", "How a student reads the dashboard", "Dashboard"),
		alerts: board("alert-flow", "From a stalled import to an alert", "Telemetry"),
	},
	/** Alex's open feedback. */
	feedback: {
		verify: {
			id: "feedback-verify",
			practice: { slug: "states-how-to-verify-the-change", name: "State how to verify the change" },
			headline: "Reviewers cannot see how to check your change",
		},
		tests: {
			id: "feedback-tests",
			practice: { slug: "ships-tests-with-the-change", name: "Include tests with the change" },
			headline: "New behavior arrives without a test",
		},
	},
	/** Alex's program with Theo. The step is due on the Friday after `NOW`. */
	plan: { name: "First release", nextStep: "Write the first test plan", due: "2026-10-23" },
	goal: "Explain my changes so that a reviewer can check them alone",
	/** Since when Slack refuses the connection of Orbit Labs. */
	slackRefusedSince: daysAgo(1),
} as const;
