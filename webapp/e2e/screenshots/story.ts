/**
 * The one invented story that the screenshots tell: the same people, work and feedback on every page.
 * An area that needs more answers than `workspace.ts` gives adds them in `areas/<area>.ts`, from these
 * facts, which it imports as `#screenshot-story`. Its handlers go before the ones of `workspace.ts`, because the first match answers.
 */
import type { ItemRef } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

/** Every screen is captured at this moment, so relative times read the same in every run. */
export const NOW = new Date("2026-10-20T09:30:00Z");
export const minutesAgo = (minutes: number) => new Date(NOW.getTime() - minutes * 60_000);
export const daysAgo = (days: number) => minutesAgo(days * 24 * 60).toISOString();

export const WORKSPACE = "orbit";

const telemetryService = "orbit-labs/telemetry-service";

function pullRequest(number: number, title: string): Wire<ItemRef> {
	return {
		container: telemetryService,
		id: `pr-${number}`,
		kind: "scm.pull_request",
		label: `#${number}`,
		provider: "GITHUB",
		title,
		url: `https://github.com/${telemetryService}/pull/${number}`,
	};
}

export const story = {
	workspaces: {
		orbit: { slug: WORKSPACE, name: "Orbit Labs" },
		harbour: { slug: "harbour", name: "Harbour Course" },
		nightwatch: { slug: "nightwatch", name: "Night Watch" },
	},
	repositories: [telemetryService, "orbit-labs/dashboard"],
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
		paging: pullRequest(219, "Page the dashboard query"),
		metrics: pullRequest(223, "Export queue depth as a metric"),
		cache: pullRequest(226, "Expire cached tenant lookups"),
	},
	/** Alex's open feedback. */
	feedback: {
		verify: {
			id: "feedback-verify",
			practice: {
				slug: "states-how-to-verify-the-change",
				name: "State how to verify the change",
				group: { slug: "review-ready-work", name: "Packaging work for review" },
			},
			headline: "Reviewers cannot see how to check your change",
		},
		tests: {
			id: "feedback-tests",
			practice: {
				slug: "ships-tests-with-the-change",
				name: "Include tests with the change",
				group: { slug: "testing-discipline", name: "Testing your changes" },
			},
			headline: "New behavior arrives without a test",
		},
	},
	/** Alex's mentoring plan with Theo. The step is due on the Friday after `NOW`. */
	plan: { name: "First release", nextStep: "Write the first test plan", due: "2026-10-23" },
	goal: "Explain my changes so that a reviewer can check them alone",
	/** Since when Slack refuses the connection of Orbit Labs. */
	slackRefusedSince: daysAgo(1),
	/** The practice whose update from the catalog waits for a decision. */
	waitingUpdate: { slug: "describe-what-and-why", name: "Describe what changed and why" },
} as const;
