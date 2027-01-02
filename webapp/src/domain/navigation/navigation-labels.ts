const work = "Work";
const practices = "Practices";
const learning = "Learning";
const people = "People";
const reviews = "Reviews";
const mentoring = "Mentoring";
const models = "AI models";
const settings = "Settings";
const workspaces = "Workspaces";
const yours = "Yours";
const workspace = "Workspace";
const usage = "Usage and budget";
const audit = "Change log";

/**
 * The one list of page names, for the sidebar, the tabs, Search and the page titles. A page behind a
 * tab is "Entry: Tab". Keys are stable command IDs.
 */
export const PAGE_LABELS = {
	"ask-hephaestus": `${mentoring}: Conversation`,
	"your-feedback": `${mentoring}: Feedback`,
	"personal-goal": `${mentoring}: Goals`,
	"your-programs": `${mentoring}: Programs`,
	programs: `${mentoring}: Programs: Manage`,
	activity: `${work}: ${yours}`,
	"workspace-activity": `${work}: ${workspace}`,
	"my-reviews": `${work}: My reviews`,
	"practice-profile": `${practices}: ${yours}`,
	"practices-across-the-workspace": `${practices}: ${workspace}`,
	"practice-setup": "Practice setup",
	"create-practice": "Create practice",
	"learning-outcomes": `${learning}: Outcomes`,
	"learning-activities": `${learning}: Activities`,
	"learning-resources": `${learning}: Resources`,
	"learning-outcomes-setup": `${learning}: Outcomes: Manage`,
	"learning-activities-setup": `${learning}: Activities: Manage`,
	"learning-resources-setup": `${learning}: Resources: Manage`,
	"learning-catalog": `${learning}: Take from the catalog`,
	"learning-releases": `${learning}: New texts of the catalog`,
	teams: people,
	members: `${people}: Manage`,
	"practice-reviews": "Overview",
	"all-reviews": `${reviews}: All reviews`,
	"review-checks": `${reviews}: Checks`,
	"review-problems": `${reviews}: Findings`,
	"sent-feedback": `${reviews}: Feedback`,
	"review-settings": `${reviews}: ${settings}`,
	runs: "Runs",
	workflows: "Workflows",
	integrations: "Integrations",
	"failed-events": "Failed events",
	"workspace-ai-models": models,
	"workspace-ai-usage": `${models}: ${usage}`,
	"workspace-settings": settings,
	"member-onboarding": `${settings}: Member onboarding`,
	"workspace-audit-log": `${settings}: ${audit}`,
	"instance-administration": "Instance administration",
	"instance-overview": "Overview",
	"instance-workspaces": workspaces,
	users: people,
	"person-data": `${people}: Data requests`,
	"instance-learning-catalog": "Learning catalog",
	"instance-ai-models": models,
	"instance-ai-usage": `${models}: ${usage}`,
	"instance-settings": settings,
	"organization-apps": "Integration apps",
	"organization-personal-ai": "Personal AI",
	"organization-ai-budget": "AI budget",
	"login-providers": `${settings}: Sign-in`,
	"instance-audit-log": `${settings}: ${audit}`,
	"provider-resource-cleanup": `${settings}: Cleanup`,
	"user-settings": settings,
	"ai-choice": "Your AI choice",
	"workspace-ai-choice": "Your AI choice in this workspace",
	privacy: "Privacy",
	imprint: "Imprint",
	accessibility: "Accessibility",
	about: "About",
} as const;

export type PageId = keyof typeof PAGE_LABELS;

/** The name of a page's entry in the sidebar: the part before its tab. */
export function entryLabel(id: PageId): string {
	const [entry = PAGE_LABELS[id]] = PAGE_LABELS[id].split(": ");
	return entry;
}
