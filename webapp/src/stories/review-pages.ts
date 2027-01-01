/** One docs page that the Review guide links to. `.storybook/shared-stories.ts` reads it from a story file. */
export interface ReviewEntry {
	/** The path of the story file under `src`, without the extension. */
	file: string;
	title: string;
	/** The name that the sidebar shows. */
	name: string;
	/** The ID of the docs page. */
	docs: string;
	/** The ID of the first story, or of the first story with the tag. */
	open: string;
	stories: number;
}

/**
 * The order in which the Review guide shows the pages of the product: by reader, and for each reader in
 * the order that the reader meets them. The key is the path of the story file under `src`, without
 * the extension. The guide reads everything else from the story files.
 * `.storybook/story-navigation.test.ts` fails when a story file with the `page` tag has no place here.
 */
export const reviewPages = [
	{
		reader: "A member",
		hint: "Each person who is signed in and belongs to a workspace.",
		pages: [
			[
				"components/patterns/navigation/shell/AppShell",
				"The frame of the app: the sidebar, the account menu and Help around each page.",
			],
			[
				"areas/organizations/workspaces/create-workspace/CreateWorkspacePage",
				"A person creates a workspace: its name and its address.",
			],
			[
				"areas/organizations/membership/onboarding/WorkspaceOnboardingPage",
				"A new member sets up Hephaestus for the workspace: their AI choice and their accounts.",
			],
			[
				"areas/organizations/membership/onboarding/FeedbackExamplePage",
				"The public example of feedback: a card, what the review found, and the revised work.",
			],
			[
				"areas/context/queries/WorkPage",
				"Work: the work from each connected tool, with filters and a period.",
			],
			[
				"areas/context/queries/overview/WorkOverview",
				"The Overview of Work: the counts of each connected tool, then the charts.",
			],
			[
				"areas/context/queries/items/WorkItemDetails",
				"One piece of work, with the feedback that the reader can open.",
			],
			[
				"integrations/github/components/WorkPage",
				"A GitHub pull request or issue, in the order of GitHub.",
			],
			[
				"integrations/gitlab/components/WorkPage",
				"A GitLab merge request or issue, in the order of GitLab.",
			],
			[
				"integrations/slack/items/thread/ThreadPage",
				"A Slack thread: the first message, its replies and the participants.",
			],
			[
				"integrations/outline/components/WorkPage",
				"An Outline document with its collection, sections and comments.",
			],
			["integrations/figma/components/WorkPage", "A FigJam board with its notes by section."],
			[
				"areas/mentoring/conversations/feedback/PracticeProfilePage",
				"The practice profile: how the reader's own work stands in each practice group, and the feedback on it.",
			],
			[
				"areas/reviews/checks/workspace/PracticesAcrossTheWorkspacePage",
				"Practices across the workspace: the reader's figures beside the typical range.",
			],
			[
				"areas/mentoring/plans/OwnMentoringPlansPage",
				"The member's own Mentoring Plans, with their milestones and dates.",
			],
			[
				"areas/mentoring/sessions/activity/HephaestusActivityPage",
				"Hephaestus activity: what Hephaestus did for the member, with its conversations, notes and tools.",
			],
			[
				"areas/organizations/membership/people/PeopleDirectory",
				"People: find a person by name or account, or open an organization, a group or a team of a connected tool.",
			],
			[
				"areas/organizations/membership/people/PersonPage",
				"One person: their connected accounts and roles.",
			],
			[
				"areas/accounts/account/settings/SettingsDialog",
				"The settings of the person, over the page that they are on.",
			],
			[
				"areas/accounts/signin/PairingApprovalPage",
				"A member lets an editor, such as the Figma plugin, act for them.",
			],
		],
	},
	{
		reader: "A workspace admin",
		hint: "The pages under Admin in the sidebar of a workspace, and the pages where an admin confirms a connection, a client or a passkey.",
		pages: [
			[
				"areas/organizations/workspaces/create-workspace/GitHubInstallationSetupPage",
				"Where GitHub sends a person after they install the GitHub App.",
			],
			[
				"areas/context/connections/admin/integrations/IntegrationCallbackPage",
				"Where a provider returns to after a connection, before Integrations confirms it.",
			],
			[
				"areas/organizations/membership/admin/members/WorkspaceMembersPage",
				"Members: invite people, set roles, remove a member and choose who is visible.",
			],
			[
				"areas/organizations/membership/admin/onboarding/WorkspaceOnboardingSettingsPage",
				"Member onboarding: what new members see after they join.",
			],
			[
				"areas/organizations/workspaces/admin/settings/WorkspaceSettingsPage",
				"Settings of the workspace: its features and its access.",
			],
			[
				"areas/ai/models/admin/workspace-llm/ModelAssignmentsPage",
				"AI models: which model runs practice reviews and which answers in conversations.",
			],
			[
				"areas/ai/usage/admin/WorkspaceLlmUsagePage",
				"Usage and budget: the model spend of this workspace beside its caps, by use and by day.",
			],
			[
				"areas/learning/adoption/admin/WorkspaceCatalogUpdatesPage",
				"Catalog updates: choose which catalog changes to apply to this workspace.",
			],
			[
				"areas/learning/adoption/admin/review/ReviewSettingsPage",
				"Review settings: how feedback is sent and which work is reviewed.",
			],
			[
				"areas/reviews/runs/admin/PracticeReviewOverviewPage",
				"The home of practice reviews: what stops reviews, if something does, then the queue, what the reviews did, the delivery and the practices.",
			],
			["areas/reviews/runs/admin/ReviewsPage", "All reviews, with filters."],
			["areas/reviews/runs/admin/ChecksListPage", "The Checks of all reviews."],
			["areas/reviews/runs/admin/ProblemsListPage", "The Problems that reviews found."],
			[
				"areas/reviews/runs/admin/FeedbackListPage",
				"The feedback that Hephaestus composed: delivered, waiting or withheld.",
			],
			[
				"areas/reviews/workflows/admin/WorkflowPage",
				"One Workflow: its source, its versions and its tests.",
			],
			["areas/mentoring/plans/admin/MentoringPlansPage", "Each Mentoring Plan of the workspace."],
			[
				"areas/mentoring/plans/admin/MentoringPlanPage",
				"One Mentoring Plan: prepare it, preview it, choose its people and publish it.",
			],
			[
				"areas/accounts/signin/McpConsentPage",
				"An admin decides which permissions an MCP client gets in one workspace.",
			],
			[
				"areas/accounts/signin/PasskeyChallengePage",
				"The server asks for a recent passkey before an administration page or action.",
			],
		],
	},
	{
		reader: "An instance admin",
		hint: "The pages of instance administration, for every workspace of the server.",
		pages: [
			["areas/learning/catalog/admin/CatalogPage", "The practice catalog of the instance."],
			[
				"areas/accounts/privacy/admin/InstancePersonDataPage",
				"Data requests: preview what Hephaestus holds about a person, then deliver or erase it.",
			],
			[
				"areas/evaluation/studies/admin/InstanceResearchPage",
				"Research: export a dataset for the research organization, then the open datasets and the reserved days.",
			],
		],
	},
	{
		reader: "A visitor",
		hint: "The pages that need no workspace: the public site, sign-in and the legal pages.",
		pages: [
			[
				"areas/operations/installation/site/landing/LandingPage",
				"The landing page: what Hephaestus is, how the feedback works and the questions that people ask.",
			],
			[
				"areas/operations/installation/site/about/AboutPage",
				"What Hephaestus is, who makes it and how to take part.",
			],
			["areas/accounts/signin/LoginPage", "Sign-in as a page of its own."],
			[
				"areas/accounts/signin/SigningInPage",
				"The return from a provider, while the session is checked.",
			],
			[
				"areas/accounts/signin/AuthErrorPage",
				"Where the server sends a sign-in or an account connection that it refused.",
			],
			[
				"areas/accounts/signin/ConsentPage",
				"The terms of the account, and research participation as a separate choice.",
			],
			[
				"areas/operations/installation/public-usage/PublicUsagePage",
				"Statistics: the current totals of this server.",
			],
			[
				"areas/notifications/subscriptions/EmailUnsubscribePage",
				"Where the unsubscribe link of an email leads.",
			],
			["areas/operations/installation/site/PrivacyPage", "The privacy notice of the operator."],
			[
				"areas/operations/installation/site/ImprintPage",
				"Who runs this server, and how to reach them.",
			],
			[
				"areas/operations/installation/site/AccessibilityPage",
				"The accessibility statement, and how to ask for help.",
			],
		],
	},
] as const satisfies readonly {
	reader: string;
	hint: string;
	pages: readonly (readonly [file: string, what: string])[];
}[];
