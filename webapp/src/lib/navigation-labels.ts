import { installations } from "@/runtime/tool-navigation";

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
	"ask-hephaestus": `${mentoring}: Conversation`,
	"your-feedback": `${mentoring}: Feedback`,
	"personal-goal": `${mentoring}: Goals`,
	"your-mentoring-plans": `${mentoring}: Plans`,
	"mentoring-plans": "Plan setup",
	activity: `${work}: ${yours}`,
	"workspace-activity": `${work}: ${workspace}`,
	"my-reviews": `${work}: My reviews`,
	"practice-profile": `${practices}: ${yours}`,
	"practices-across-the-workspace": `${practices}: ${workspace}`,
	"practice-setup": "Practice setup",
	"create-practice": "Create practice",
	teams: people,
	members: `${people}: Members`,
	"practice-reviews": "Overview",
	"all-reviews": `${reviews}: All reviews`,
	"review-checks": `${reviews}: Checks`,
	"review-problems": `${reviews}: Problems`,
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
	[installations.id]: `${workspaces}: ${installations.tab}`,
	"instance-failed-events": `${workspaces}: Failed events`,
	users: people,
	"person-data": `${people}: Data requests`,
	"practice-catalog": "Practice catalog",
	"instance-ai-models": models,
	"instance-ai-usage": `${models}: ${usage}`,
	reports: "Product feedback",
	"instance-settings": settings,
	"organization-apps": "Integration apps",
	"organization-personal-ai": "Personal AI",
	"login-providers": `${settings}: Sign-in`,
	"instance-audit-log": `${settings}: ${audit}`,
	"provider-resource-cleanup": `${settings}: Cleanup`,
	"research-datasets": "Research",
	"user-settings": settings,
	"ai-choice": "Your AI choice",
	"feedback-history": "Feedback you sent",
	"get-started": "Get started",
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
