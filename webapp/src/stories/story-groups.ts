import { groups, primitiveId } from "./primitive-groups.ts";

export const productAreas = [
	{
		id: "accounts",
		name: "Accounts",
		task: "Sign in, manage sessions, change your privacy choices or read the change log.",
		example: "signin-LoginPage",
		link: "Sign-in page",
	},
	{
		id: "organizations",
		name: "Organizations",
		task: "Invite members, set roles and choose who is visible.",
		example: "membership-WorkspaceMembersPage",
		link: "Workspace members",
	},
	{
		id: "context",
		name: "Context",
		task: "Connect a provider, check which data syncs and explore project activity.",
		example: "connections-admin-integrations-WorkspaceConnectionList",
		link: "Integration status",
	},
	{
		id: "learning",
		name: "Learning",
		task: "Define a practice and choose where feedback goes.",
		example: "material-admin-PracticeDefinitionForm",
		link: "Practice editor",
	},
	{
		id: "reviews",
		name: "Reviews",
		task: "Inspect evidence, review results and problems.",
		example: "runs-admin-PracticeReviewOverviewPage",
		link: "Review overview",
	},
	{
		id: "evaluation",
		name: "Evaluation",
		task: "Add test cases and compare the answers with the expected ones.",
		example: "runs-calibration-WorkflowTests",
		link: "Workflow tests",
	},
	{
		id: "mentoring",
		name: "Mentoring",
		task: "Discuss feedback, or open a practice profile.",
		example: "conversations-feedback-PracticeProfilePage",
		link: "Practices",
	},
	{
		id: "plans",
		name: "Plans",
		task: "Set your goals. Follow a program step by step, or set one up for others.",
		example: "steps-OwnProgramsPage",
		link: "Programs",
	},
	{
		id: "profile",
		name: "Profile",
		task: "Say how you want feedback.",
		example: "preferences-ProfileSettings",
		link: "Profile",
	},
	{
		id: "notifications",
		name: "Notifications",
		task: "Check email delivery.",
		example: "delivery-InstanceEmailCard",
		link: "Email delivery",
	},
	{
		id: "ai",
		name: "AI",
		task: "Assign models and track spending.",
		example: "models-assignments-ModelAssignmentsPage",
		link: "Model assignments",
	},
	{
		id: "operations",
		name: "Operations",
		task: "Check the instance configuration, releases and usage.",
		example: "installation-InstanceConfigurationReadinessCard",
		link: "Configuration checks",
	},
	{
		id: "platform",
		name: "Platform",
		task: "Group the settings of a page.",
		example: "navigation-shared-SettingsGroup",
		link: "Settings group",
	},
];

/** A shared pattern's directory sets its sidebar group and the link from Workflows. */
export const patternGroups = {
	page: "Page structure",
	navigation: "App navigation",
	details: "Links and drawers",
	forms: "Forms and actions",
	access: "Access",
	results: "Filters and results",
	status: "Status and errors",
	content: "Content and metadata",
	metrics: "Metrics",
	conversation: "Conversation",
} as const;

export function patternGroup(key: string) {
	const entry = Object.entries(patternGroups).find(([folder]) => folder === key);
	if (!entry) {
		throw new Error(`Unknown pattern folder: ${key}`);
	}
	return `patterns/${entry[1]}`;
}

/** The sidebar names these groups by what a reader looks for. The folder keeps the shorter name in each address. */
export const groupLabels: Record<string, string> = {
	"Filters and results": "Lists, tables and filters",
	Metrics: "Charts and metrics",
	"Status and errors": "Empty, loading and error states",
};

export const rootLabels: Record<string, string> = {
	foundations: "Foundations",
	ui: "UI",
	domain: "Domain",
	patterns: "Patterns",
	integrations: "Integrations",
	areas: "Areas",
	site: "Site",
	app: "App",
};

export function primitiveFile(part: string) {
	return part === "Toast Host" ? "ToastHost" : primitiveId(part);
}

export const primitiveGroups = groups.map(({ name, parts }) => ({
	prefix: `ui/${name}`,
	files: parts.map(primitiveFile),
}));

function docs(prefix: string, file: string) {
	const id = `${prefix}/${file}`.toLowerCase().replaceAll(/[ /]/gu, "-");
	return `./?path=/docs/${id}--docs`;
}

export function patternDocs(folder: keyof typeof patternGroups, file: string) {
	return docs(patternGroup(folder), file);
}

export function primitiveDocs(file: string) {
	const group = primitiveGroups.find(({ files }) => files.includes(file));
	if (!group) {
		throw new Error(`No Storybook group for ${file}`);
	}
	return docs(group.prefix, file);
}
