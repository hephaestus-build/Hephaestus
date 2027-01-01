/**
 * Every docs page and section that the web app links to, by a name that says what the reader gets.
 * A component names an entry (`<DocLink doc="upgradeGuide">`), never a URL. When a docs page moves,
 * its entry here is the one line in the app to change. A reworded heading keeps its ID
 * (`docs/contributor/documentation-guide.mdx` § File names), so its entry stays.
 * `docs/package.json` runs `scripts/check-doc-targets.ts` after each docs build: a target that the
 * built site does not have fails the build.
 *
 * This file is plain data with no imports, because that check imports it in Node.
 * `@/lib/docs-url` adds the docs site for the build: the latest release, or the next one.
 */

/** A page of the docs site, as its path below the site root, and optionally one heading on it. */
export interface DocTarget {
	readonly path: "" | `${"user" | "admin" | "contributor"}/${string}`;
	// The heading's `id` in the built page. A reworded heading keeps it with an explicit ID, in the
	// form that the docs site reads: `## New words [#old-id]`.
	readonly anchor?: string;
}

export const DOC_TARGETS = {
	// The public pages of the site.
	home: { path: "" },
	accessibility: { path: "user/accessibility" },
	adminGuide: { path: "admin/overview" },
	contributorGuide: { path: "contributor/overview" },
	conversationExamples: { path: "user/ask-hephaestus", anchor: "try-something-out" },
	firstSteps: { path: "admin/first-steps" },
	legalPages: { path: "admin/legal-pages" },
	privacy: { path: "user/privacy" },
	research: { path: "user/research" },
	teamRequirements: { path: "admin/overview", anchor: "what-you-need" },
	useInACourse: { path: "user/use-in-a-course" },
	userGuide: { path: "user/overview" },
	whoCanSeeWhat: { path: "user/privacy", anchor: "who-can-see-what" },

	// Setup steps that the reader finishes outside Hephaestus.
	newPublicAddress: { path: "admin/new-public-address" },
	installationGuide: { path: "admin/kubernetes" },
	figmaIntegration: {
		path: "admin/configuration-readiness",
		anchor: "connect-figma-to-a-workspace",
	},
	githubAppSetup: { path: "admin/github-integration", anchor: "github-app-mode" },
	outlineIntegration: { path: "admin/connect-outline" },
	slackPermissions: { path: "admin/connect-slack", anchor: "create-the-slack-app" },
	slackIntegration: { path: "admin/connect-slack" },
	unreadableCredential: {
		path: "admin/credential-key-rotation",
		anchor: "a-credential-the-running-key-cannot-read",
	},

	// Sections of the two admin consoles.
	failedEventReplay: { path: "admin/webhook-replay" },
	upgradeGuide: { path: "admin/upgrade" },
	membersAiChoices: { path: "user/ai-models", anchor: "data-handling-and-ai-choices" },
	modelSetup: { path: "admin/ai-providers", anchor: "1-the-staged-flow-and-why-it-is-staged" },
	practiceGuideWriting: { path: "user/practices", anchor: "add-a-guide" },

	// Errors whose fix the docs give.
	unconfirmedUsageCost: {
		path: "admin/ai-providers",
		anchor: "missing-prices-and-unverified-measurements",
	},
} as const satisfies Record<string, DocTarget>;

export type DocKey = keyof typeof DOC_TARGETS;
