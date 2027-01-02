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
				"app/shell/layout/AppShell",
				"The frame of the app: the sidebar, the account menu and Help around each page.",
			],
			[
				"modules/organizations/workspaces/create/CreateWorkspacePage",
				"A person creates a workspace: its name and its address.",
			],
			[
				"modules/organizations/membership/onboarding/WorkspaceOnboardingPage",
				"A new member sets up Hephaestus for the workspace: their AI choice and their accounts.",
			],
			[
				"modules/organizations/membership/onboarding/FeedbackExamplePage",
				"The public example of feedback: a card, what the review found, and the revised work.",
			],
			[
				"areas/context/items/WorkPage",
				"Work: the work from each connected tool, with filters and a period.",
			],
			[
				"areas/context/items/overview/WorkOverview",
				"The Overview of Work: the counts of each connected tool, then the charts.",
			],
			[
				"areas/context/items/items/WorkItemDetails",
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
				"areas/profile/overview/ProfilePage",
				"The Profile: feedback from Hephaestus, what the reader chose to work on, and what reviews say about their work in each competency.",
			],
			[
				"areas/reviews/checks/workspace/PracticesAcrossTheWorkspacePage",
				"Practices across the workspace: the reader's figures beside the typical range.",
			],
			[
				"modules/learning/outcomes/LearningOutcomesPage",
				"Learning, Outcomes: what a member can get better at.",
			],
			[
				"modules/learning/outcomes/LearningOutcomePage",
				"One outcome: what it is, what to try and what helps.",
			],
			[
				"modules/learning/activities/LearningActivitiesPage",
				"Learning, Activities: what a member can try.",
			],
			[
				"modules/learning/activities/LearningActivityPage",
				"One activity: how to do it and the outcomes that it helps with.",
			],
			[
				"modules/learning/resources/LearningResourcesPage",
				"Learning, Resources: what a member can read or watch.",
			],
			[
				"modules/learning/resources/LearningResourcePage",
				"One resource: what it gives and where to open it.",
			],
			[
				"modules/plans/steps/OwnProgramsPage",
				"The member's own programs, with their steps and due dates.",
			],
			[
				"areas/mentoring/conversations/activity/HephaestusActivityPage",
				"Hephaestus activity: what Hephaestus did for the member, with its conversations, notes and tools.",
			],
			[
				"areas/context/people/PeopleDirectory",
				"People: find a person by name or account, or open an organization, a group or a team of a connected tool.",
			],
			["areas/context/people/PersonPage", "One person: their linked accounts and roles."],
			[
				"app/settings/SettingsDialog",
				"The settings of the person, over the page that they are on.",
			],
			[
				"modules/organizations/workspaces/pairing/PairingApprovalPage",
				"A member lets an editor, such as the Figma plugin, act for them.",
			],
		],
	},
	{
		reader: "A workspace admin",
		hint: "The pages under Admin in the sidebar of a workspace, and the pages where an admin confirms a connection, a client or a passkey.",
		pages: [
			[
				"areas/context/connections/github-setup/GitHubInstallationSetupPage",
				"Where GitHub sends a person after they install the GitHub App.",
			],
			[
				"areas/context/connections/admin/integrations/IntegrationCallbackPage",
				"Where a provider returns to after a connection, before Integrations confirms it.",
			],
			[
				"modules/organizations/membership/WorkspaceMembersPage",
				"Members: invite people, set roles, remove a member and choose who is visible.",
			],
			[
				"modules/organizations/membership/onboarding/WorkspaceOnboardingSettingsPage",
				"Member onboarding: what new members see after they join.",
			],
			[
				"modules/organizations/workspaces/WorkspaceSettingsPage",
				"Settings of the workspace: its features and its access.",
			],
			[
				"modules/ai/models/assignments/ModelAssignmentsPage",
				"AI models: which model runs practice reviews and which answers in conversations.",
			],
			[
				"modules/ai/budgets/WorkspaceLlmUsagePage",
				"Usage and budget: the model spend of this workspace beside its caps, by use and by day.",
			],
			[
				"modules/learning/outcomes/LearningOutcomesManagePage",
				"Learning, Manage: the outcomes, their order and their drafts.",
			],
			[
				"modules/learning/activities/LearningActivitiesManagePage",
				"Learning, Manage: the activities.",
			],
			[
				"modules/learning/resources/LearningResourcesManagePage",
				"Learning, Manage: the resources.",
			],
			[
				"modules/learning/entry/EntryManagePage",
				"One outcome, activity or resource: write it, connect it and publish it.",
			],
			[
				"modules/learning/entry/TakeFromCatalogPage",
				"Take from the catalog: choose what Hephaestus ships for this workspace.",
			],
			[
				"modules/learning/entry/LearningReleasesPage",
				"New texts of the catalog: compare each new text with the one in use and decide.",
			],
			[
				"areas/learning/catalog/adoption/admin/review/ReviewSettingsPage",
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
				"app/reviews/FeedbackListPage",
				"The feedback that Hephaestus composed: delivered, waiting or withheld.",
			],
			[
				"areas/reviews/workflows/admin/WorkflowPage",
				"One Workflow: its source, its versions and its tests.",
			],
			["modules/plans/programs/ProgramsPage", "Each program of the workspace."],
			[
				"modules/plans/programs/ProgramPage",
				"One program: prepare it, preview it, choose its people and publish it.",
			],
			[
				"modules/accounts/clients/McpConsentPage",
				"An admin decides which permissions an MCP client gets in one workspace.",
			],
			[
				"modules/accounts/signin/PasskeyChallengePage",
				"The server asks for a recent passkey before an administration page or action.",
			],
		],
	},
	{
		reader: "An instance admin",
		hint: "The pages of instance administration, for every workspace of the server.",
		pages: [
			[
				"modules/learning/entry/catalog/LearningCatalogPage",
				"Learning catalog: what each workspace can take, and its order.",
			],
			[
				"modules/learning/entry/catalog/CatalogEntryPage",
				"One entry of the catalog: change its text, hide it or reset it.",
			],
			[
				"modules/accounts/privacy/InstancePersonDataPage",
				"Data requests: preview what Hephaestus holds about a person, then deliver or erase it.",
			],
		],
	},
	{
		reader: "A visitor",
		hint: "The pages that need no workspace: the public site, sign-in and the legal pages.",
		pages: [
			[
				"site/landing/LandingPage",
				"The landing page: what Hephaestus is, how the feedback works and the questions that people ask.",
			],
			["site/about/AboutPage", "What Hephaestus is, who makes it and how to take part."],
			["modules/accounts/signin/LoginPage", "Sign-in as a page of its own."],
			[
				"modules/accounts/signin/SigningInPage",
				"The return from a provider, while the session is checked.",
			],
			[
				"modules/accounts/signin/AuthErrorPage",
				"Where the server sends a sign-in or an account connection that it refused.",
			],
			[
				"modules/accounts/privacy/ConsentPage",
				"The terms of the account, and research participation as a separate choice.",
			],
			[
				"modules/operations/installation/PublicUsagePage",
				"Statistics: the current totals of this server.",
			],
			[
				"modules/notifications/subscriptions/EmailUnsubscribePage",
				"Where the unsubscribe link of an email leads.",
			],
			["site/PrivacyPage", "The privacy notice of the operator."],
			["site/ImprintPage", "Who runs this server, and how to reach them."],
			["site/AccessibilityPage", "The accessibility statement, and how to ask for help."],
		],
	},
] as const satisfies readonly {
	reader: string;
	hint: string;
	pages: readonly (readonly [file: string, what: string])[];
}[];
