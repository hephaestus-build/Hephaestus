const work = "Work";
const practices = "Practices";
const people = "People";
const reviews = "Reviews";
const mentoring = "Mentoring";
const models = "AI models";
const settings = "Settings";
const workspaces = "Workspaces";
const yours = "Yours";
const workspace = "Workspace";
const usage = "Usage and budget";
const audit = "Audit log";

/**
 * The one list of page names, for the sidebar, the tabs, Search and the page titles. A page behind a
 * tab is "Entry: Tab". Keys are stable command IDs.
 */
export const PAGE_LABELS = {
	"ask-hephaestus": "Ask Hephaestus",
	activity: `${work}: ${yours}`,
	"workspace-activity": `${work}: ${workspace}`,
	"my-reviews": `${work}: My reviews`,
	"practice-profile": `${practices}: ${yours}`,
	"practices-across-the-workspace": `${practices}: ${workspace}`,
	"practice-setup": "Practice setup",
	"practice-updates": "Catalog updates",
	"create-practice": "Create practice",
	teams: people,
	members: `${people}: Members`,
	"team-setup": `${people}: Team setup`,
	"workspace-overview": "Overview",
	"practice-reviews": reviews,
	"all-reviews": `${reviews}: All reviews`,
	"review-observations": `${reviews}: Results`,
	"review-problems": `${reviews}: Problems`,
	"review-settings": `${settings}: Reviews and feedback`,
	"sent-feedback": `${mentoring}: Feedback`,
	"mentoring-plans": `${mentoring}: Plans`,
	integrations: `${settings}: Integrations`,
	"failed-events": "Failed events",
	"workspace-ai-models": `${settings}: ${models}`,
	"workspace-ai-usage": `${settings}: ${usage}`,
	"workspace-settings": settings,
	"workspace-security": `${settings}: Security`,
	"member-onboarding": `${settings}: Member onboarding`,
	"workspace-audit-log": `${settings}: ${audit}`,
	"team-projects": "Team projects",
	"instance-administration": "Instance administration",
	"instance-overview": "Overview",
	"instance-workspaces": workspaces,
	"github-installations": `${workspaces}: GitHub installations`,
	"instance-failed-events": `${workspaces}: Failed events`,
	users: people,
	"person-data": `${people}: Data requests`,
	"practice-catalog": "Practice catalog",
	"instance-ai-models": models,
	"instance-ai-usage": `${models}: ${usage}`,
	reports: "Product feedback",
	"instance-settings": settings,
	"login-providers": `${settings}: Sign-in`,
	"instance-audit-log": `${settings}: ${audit}`,
	"provider-resource-cleanup": `${settings}: Cleanup`,
	"research-datasets": "Research",
	"user-settings": "Your settings",
	"ai-choice": "Your AI choice",
	"personal-goal": "Personal goal",
	"your-mentoring-plans": "Mentoring plans",
	"feedback-history": "Product feedback you sent",
} as const;

export type PageId = keyof typeof PAGE_LABELS;

/** The name of a page's entry in the sidebar: the part before its tab. */
export function entryLabel(id: PageId): string {
	const [entry = PAGE_LABELS[id]] = PAGE_LABELS[id].split(": ");
	return entry;
}
