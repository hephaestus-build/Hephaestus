import { groups, primitiveId } from "./primitive-groups.ts";

export const productAreas = [
	{
		id: "accounts",
		name: "Accounts",
		task: "Sign in, manage sessions or change your privacy choices.",
		example: "settings-SettingsDialog",
		link: "Settings",
	},
	{
		id: "workspaces",
		name: "Workspaces",
		task: "Invite members, set roles and choose who is visible.",
		example: "admin-members-WorkspaceMembersPage",
		link: "Workspace members",
	},
	{
		id: "connections",
		name: "Connections",
		task: "Connect a provider and check which data syncs.",
		example: "admin-integrations-WorkspaceConnectionList",
		link: "Integration status",
	},
	{
		id: "work",
		name: "Work",
		task: "Explore contributions and project activity.",
		example: "WorkPage",
		link: "Work",
	},
	{
		id: "practices",
		name: "Practices",
		task: "Define a practice and choose where feedback goes.",
		example: "admin-practice-editor-PracticeDefinitionForm",
		link: "Practice editor",
	},
	{
		id: "reviews",
		name: "Reviews",
		task: "Inspect evidence, review results and problems.",
		example: "admin-practice-reviews-PracticeReviewOverviewPage",
		link: "Review overview",
	},
	{
		id: "mentoring",
		name: "Mentoring",
		task: "Discuss feedback, open a practice profile or follow a mentoring plan.",
		example: "feedback-PracticeProfilePage",
		link: "Practices",
	},
	{
		id: "ai",
		name: "AI",
		task: "Assign models and track spending.",
		example: "admin-workspace-llm-ModelAssignmentsPage",
		link: "Model assignments",
	},
	{
		id: "actions",
		name: "Actions",
		task: "Pause or resume outgoing messages.",
		example: "admin-instance-OperatingModeCard",
		link: "Operating mode",
	},
	{
		id: "operations",
		name: "Operations",
		task: "Check the instance configuration, releases and usage.",
		example: "admin-instance-InstanceConfigurationReadinessCard",
		link: "Configuration checks",
	},
	{
		id: "site",
		name: "Public site",
		task: "Introduce Hephaestus to visitors.",
		example: "landing-LandingPage",
		link: "Landing page",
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
	"practice-vocabulary": "Practice feedback",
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
	ui: "Primitives",
	patterns: "Patterns",
	integrations: "Integrations",
	product: "Product areas",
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
