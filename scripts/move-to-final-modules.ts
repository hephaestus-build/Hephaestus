// A tool for one move: it puts the server packages and the web app areas of pull request #8396 into their final
// modules. Delete this file and its test when the last branch of #8396 has been moved.
//
// Use: node scripts/move-to-final-modules.ts [plan | imports | apply | verify | carry <join before the move> <moved join>] [--parts]
//   --privacy-spi moves only the shared privacy interfaces. Add --parts to include them in the full move.
//   verify   starts the application in an integration test. Run on the build host after the move and repairs.
//   Step 1, without --parts: the twelve top modules, which Felix approved. The folders below a top module stay.
//   Step 2, with --parts: also the parts inside the modules. Use it when the parts are approved, not before.
//   plan     prints each old package with its new name, and changes nothing.
//   imports  counts the imports between the new modules and between the parts of Context, and changes nothing.
//   apply    moves the files and rewrites the names. It refuses a tree with uncommitted changes.
//   carry    brings the checked-out branch onto the moved join. Each commit since the join before the move gets its
//            moved tree, and these commits are then rebased. The branch itself stays; the result is a detached HEAD.
//
// Do not run apply on a branch and then rebase or merge it onto the moved join with plain Git. Git then compares
// with the tree before the move, must find each rename on both sides, and reports conflicts that do not exist.
// carry compares moved trees only, so the conflicts are those that the branch has with the join without the move.
//
// The names are in the tables TOP, PARTS, TOP_MOVES, PART_MOVES and AREA_MOVES, and nowhere else. The script has no list of single edits.
// The result depends on the tree alone. A tree that is already moved has no old package, so a second run changes nothing.
// It moves whole packages only. The classes that must leave their package are in the map, not here.

import { execFileSync, spawnSync } from "node:child_process";
import {
	copyFileSync,
	mkdtempSync,
	rmSync,
	existsSync,
	mkdirSync,
	readFileSync,
	renameSync,
	rmdirSync,
	writeFileSync,
} from "node:fs";
import path from "node:path";
import process from "node:process";

// ---------------------------------------------------------------------------------------------------------------------
// Names, on two levels. Change a name here and nowhere else.
// ---------------------------------------------------------------------------------------------------------------------

/** The top modules. Felix approved these names on 1 January 2027. */
const TOP = {
	context: "context",
	learning: "learning",
	profile: "profile",
	evaluation: "evaluation",
	organizations: "organizations",
	notifications: "notifications",
	operations: "operations",
} as const;

/**
 * The parts inside a module, as final-form/FINAL.md names them (1 January 2027, approved).
 * A rule below names a package only where the whole package has one home. Most classes of these modules are in
 * layer packages (spi, adapter, contract, dto, mcp) or in one large package, and move by hand: see the map.
 * A folder of one integration is sorted by the kind of its items today, and the tree sorts by part. So a rule can
 * only place such a folder as a whole; the map (section 18.1) lists what a person splits afterwards.
 */
const PARTS = {
	// Context.
	entities: "entities",
	items: "items",
	actors: "actors",
	relations: "relations",
	events: "events",
	evidence: "evidence",
	queries: "queries",
	commands: "commands",
	access: "access",
	sync: "sync",
	connections: "connections",
	integrations: "integrations",
	// Git is an integration of its own, connected through GitHub or GitLab (FINAL.md). There is no folder for what
	// only these two share: each class of work.scm goes to Git, to one of the two, or to a part of Context, by hand.
	// The list is final-form/state/STRUCTURE-scm-classes.tsv.
	git: "git",
	// Inside one integration. It mirrors Context and adds the declaration.
	declaration: "declaration",
	webhooks: "webhooks",
	jobs: "jobs",
	// The types of an integration that other modules use. The target has no such folder: see the map.
	providerContract: "contract",
	// Mentoring.
	plans: "plans",
	conversations: "conversations",
	// AI.
	providers: "providers",
	models: "models",
	usage: "usage",
	// Operations.
	installation: "installation",
	releases: "releases",
	health: "health",
	recovery: "recovery",
	// Notifications.
	subscriptions: "subscriptions",
	delivery: "delivery",
	// Platform.
	audit: "audit",
	testmode: "testmode",
	// Reviews.
	workflows: "workflows",
	triggers: "triggers",
	runs: "runs",
	checks: "checks",
	findings: "findings",
	disputes: "disputes",
	// Learning. A practice is one kind of material, and the practice groups become the first competencies.
	competencies: "competencies",
	material: "material",
	catalog: "catalog",
	// Evaluation.
	cases: "cases",
	configurations: "configurations",
	judgments: "judgments",
	studies: "studies",
	// Organizations.
	membership: "membership",
	// Accounts.
	signin: "signin",
	sessions: "sessions",
	identities: "identities",
	clients: "clients",
	privacy: "privacy",
} as const;

const NAMES = { ...TOP, ...PARTS } as const;

const DISPLAY_NAMES: Readonly<Record<string, string>> = {
	[NAMES.context]: "Context",
	[NAMES.profile]: "Profile",
	[NAMES.evaluation]: "Evaluation",
	[NAMES.organizations]: "Organizations",
	[NAMES.notifications]: "Notifications",
};

const PROVIDERS = ["github", "gitlab", "slack", "outline", "figma"] as const;

const c = NAMES.context;
const integration = (provider: string) => `${c}.${NAMES.integrations}.${provider}`;
const entities = `${c}.${NAMES.entities}`;
const mentoringSessions = `mentoring.${NAMES.sessions}`;

/** Step 2 is asked for with --parts. Without it the script makes step 1. */
const WITH_PARTS = process.argv.includes("--parts");
const PRIVACY = process.argv.includes("--privacy-spi");
const ONLY_PRIVACY = PRIVACY && !WITH_PARTS;

type Rules = ReadonlyArray<readonly [old: string, moved: string]>;

/**
 * Step 1: an old package and its place in an approved top module. The folders below a top module stay as they are,
 * so the old modules connections, work and actions are three folders of Context. The Slack conversations stay in
 * Mentoring until the integrations have their folder. The emergency stop and silent mode have no rule: they go away
 * (MODULES.md), so they stay in the folder of actions. A rule to Operations would also make Context use Operations.
 */
const TOP_MOVES: Rules = [
	["connections", `${NAMES.context}.connections`],
	["work", `${NAMES.context}.work`],
	["actions", `${NAMES.context}.actions`],
	["actions.notification", NAMES.notifications],
	["actions.notices", `${NAMES.notifications}.notices`],
	["actions.restore", `${NAMES.operations}.restore`],
	// Approved as a whole, and new classes of Git are written here before the move: so they move once.
	["work.git", `${NAMES.context}.${NAMES.integrations}.${NAMES.git}`],
	["mentoring.memory", NAMES.profile],
	["practices", NAMES.learning],
	["reviews.calibration", `${NAMES.evaluation}.calibration`],
	["workspaces", `${NAMES.organizations}.workspaces`],
	["accounts.organization", `${NAMES.organizations}.organization`],
];

/** Step 2: an old package and its final name, with the parts. The names are those of the tree before step 1. */
const PART_MOVES: Rules = [
	// Context.
	["connections", `${c}.${NAMES.connections}`],
	["connections.inbox", `${c}.${NAMES.sync}.inbox`],
	["connections.webhook", `${c}.${NAMES.sync}.webhook`],
	// The root of connections/integrations holds what a connection asks of each integration, so it stays below.
	...PROVIDERS.flatMap(
		(p) =>
			[
				[`connections.integrations.${p}`, `${integration(p)}.${NAMES.connections}`],
				[
					`connections.integrations.${p}.webhook`,
					`${integration(p)}.${NAMES.sync}.${NAMES.webhooks}.ingress`,
				],
				[
					`connections.contract.${p}`,
					`${integration(p)}.${NAMES.connections}.${NAMES.providerContract}`,
				],
			] as const,
	),
	["work", `${entities}.${NAMES.items}`],
	["work.itemevent", `${entities}.${NAMES.events}`],
	["work.people", `${c}.${NAMES.queries}.people`],
	["work.api", `${c}.${NAMES.queries}`],
	["work.activity", `${c}.${NAMES.queries}.activity`],
	["work.workspace", `${c}.${NAMES.queries}.workspace`],
	["work.sync", `${c}.${NAMES.sync}`],
	["work.events", `${c}.${NAMES.sync}.events`],
	["work.evidence", `${c}.${NAMES.evidence}`],
	["work.fabric", `${c}.${NAMES.evidence}.fabric`],
	["work.submission", `${c}.${NAMES.evidence}.submission`],
	["work.host", `${c}.${NAMES.evidence}.host`],
	["work.git", integration(NAMES.git)],
	["work.scm.domain.commit", `${integration(NAMES.git)}.commit`],
	["work.scm.domain.workdir", `${integration(NAMES.git)}.workdir`],
	...PROVIDERS.flatMap(
		(p) =>
			[
				[`work.integrations.${p}`, `${integration(p)}.${NAMES.entities}.${NAMES.items}`],
				[`work.integrations.${p}.sync`, `${integration(p)}.${NAMES.sync}.${NAMES.jobs}`],
				[`work.integrations.${p}.webhook`, `${integration(p)}.${NAMES.sync}.${NAMES.webhooks}`],
				[`work.integrations.${p}.privacy`, `${integration(p)}.${NAMES.privacy}`],
				[`work.integrations.${p}.manifest`, `${integration(p)}.${NAMES.declaration}`],
				[`work.integrations.${p}.people`, `${integration(p)}.${NAMES.queries}.people`],
				[`work.integrations.${p}.user`, `${integration(p)}.${NAMES.entities}.${NAMES.actors}`],
			] as const,
	),
	["actions", `${c}.${NAMES.commands}`],
	...PROVIDERS.map(
		(p) => [`actions.integrations.${p}`, `${integration(p)}.${NAMES.commands}`] as const,
	),
	// Slack conversation handlers still call Mentoring. Their adapters must be separated before they can move.
	// Notifications. A notice about a connection belongs to the connections of Context.
	["actions.notification", NAMES.notifications],
	["actions.notification.preferences", `${NAMES.notifications}.${NAMES.subscriptions}`],
	["actions.notification.email", `${NAMES.notifications}.${NAMES.delivery}.email`],
	["actions.notices", `${c}.${NAMES.connections}.notices`],
	// Operations.
	["actions.restore", `${NAMES.operations}.${NAMES.recovery}`],

	["operations.configuration", `${NAMES.operations}.${NAMES.installation}.configuration`],
	["operations.settings", `${NAMES.operations}.${NAMES.installation}.settings`],
	["operations.feature", `${NAMES.operations}.${NAMES.installation}.feature`],
	["operations.usage", `${NAMES.operations}.${NAMES.installation}.usage`],
	["operations.release", `${NAMES.operations}.${NAMES.releases}`],
	["operations.browserfaults", `${NAMES.operations}.${NAMES.health}.browserfaults`],
	["operations.webvitals", `${NAMES.operations}.${NAMES.health}.webvitals`],
	["operations.metrics", `${NAMES.operations}.${NAMES.health}.metrics`],
	// Mentoring and Profile. The 159 classes of feedback move as they are.
	["mentoring.memory", NAMES.profile],
	["mentoring.plan", `mentoring.${NAMES.plans}`],
	["mentoring.conversation", `mentoring.${NAMES.conversations}`],
	["mentoring.feedback", `mentoring.${NAMES.conversations}.feedback`],
	["mentoring.provenance", `mentoring.${NAMES.conversations}.provenance`],
	["mentoring.runtime", mentoringSessions],
	["mentoring.relationship", `${mentoringSessions}.relationship`],
	// AI.
	["ai.catalog", `ai.${NAMES.models}`],
	["ai.proxy", `ai.${NAMES.providers}.probe`],
	// Platform. Its evaluation folder is the switch for test runs, which every module reads.
	["platform.evaluation", `platform.${NAMES.testmode}`],

	["accounts.audit.spi", `platform.${NAMES.audit}.spi`],

	// The privacy interfaces and audit implementations still import Accounts.

	// Reviews. By the name of the package; the 218 classes of reviews.review and the 130 of reviews.spi move by hand.
	["reviews.check", `reviews.${NAMES.checks}`],
	["reviews.profile", `reviews.${NAMES.checks}.history`],
	["reviews.acrossworkspace", `reviews.${NAMES.checks}.acrossworkspace`],
	["reviews.problem", `reviews.${NAMES.findings}`],
	["reviews.runtime", `reviews.${NAMES.runs}`],
	["reviews.job", `reviews.${NAMES.runs}.job`],
	["reviews.step", `reviews.${NAMES.runs}.step`],
	["reviews.trace", `reviews.${NAMES.runs}.trace`],
	["reviews.handler", `reviews.${NAMES.triggers}.handler`],
	["reviews.review.schedule", `reviews.${NAMES.triggers}.schedule`],
	// Learning. practices.practice holds the practices (material) and their groups (competencies), so a person
	// splits it, and practices.version follows the practices: see the map.
	["practices", NAMES.learning],
	// Evaluation.
	["reviews.calibration", `${NAMES.evaluation}.calibration`],
	["reviews.calibration.cases", `${NAMES.evaluation}.${NAMES.cases}`],
	["reviews.calibration.review", `${NAMES.evaluation}.${NAMES.runs}`],
	["operations.evaluation", `${NAMES.evaluation}.operations`],

	// Organizations.
	["workspaces", `${NAMES.organizations}.workspaces`],
	["workspaces.onboarding", `${NAMES.organizations}.${NAMES.membership}.onboarding`],
	["accounts.organization", `${NAMES.organizations}.organization`],
	// Accounts. By the name of the package.
	["accounts.auth.webauthn", `accounts.${NAMES.signin}.webauthn`],
	["accounts.auth.oauth", `accounts.${NAMES.signin}.oauth`],
	["accounts.auth.stepup", `accounts.${NAMES.signin}.stepup`],
	["accounts.auth.provider", `accounts.${NAMES.signin}.provider`],
	["accounts.auth.ratelimit", `accounts.${NAMES.signin}.ratelimit`],
	["accounts.auth.clientsession", `accounts.${NAMES.sessions}.clientsession`],
	["accounts.auth.jwt", `accounts.${NAMES.sessions}.jwt`],
	["accounts.identity", `accounts.${NAMES.identities}`],
	["accounts.mcp", `accounts.${NAMES.clients}.mcp`],
	["accounts.auth.mcp", `accounts.${NAMES.clients}.authorization`],
	["accounts.auth.consent", `accounts.${NAMES.privacy}.consent`],
	["accounts.auth.export", `accounts.${NAMES.privacy}.export`],
];

/** A folder of webapp/src/areas and its new name. The longest old name wins. Step 1 leaves out the last line. */
const AREA_MOVES: Rules = [
	["connections", `${NAMES.context}/connections`],
	["work", `${NAMES.context}/work`],
	["actions", `${NAMES.context}/actions`],
	["actions/notices", `${NAMES.notifications}/notices`],
	["practices", NAMES.learning],
	["mentoring/profile", NAMES.profile],
	["reviews/calibration", `${NAMES.evaluation}/calibration`],
	["workspaces", NAMES.organizations],
	["reviews/profile", `reviews/${NAMES.checks}/history`],
];

const AREA_PARTS: Rules = [
	["accounts/admin/instance", "organizations/organization/admin"],
	["accounts/admin/login-providers", "accounts/signin/admin"],
	["accounts/admin/privacy", "accounts/privacy/admin"],
	["accounts/admin/users", "accounts/account/admin"],
	["accounts/auth", "accounts/signin"],
	["accounts/help", "operations/productfeedback/help"],
	["accounts/restore-notice", "operations/recovery/notice"],
	["accounts/settings", "accounts/account/settings"],
	["actions/admin/instance", "context/commands/admin"],
	["actions/notices", "context/connections/notices"],
	["ai/admin/usage", "ai/usage/admin"],
	["ai/admin", "ai/models/admin"],
	["connections/admin/instance", "operations/installation/admin/address"],
	["mentoring/activity", "mentoring/sessions/activity"],
	["mentoring/admin/plans", "mentoring/plans/admin"],
	["mentoring/conversation", "mentoring/conversations"],
	["mentoring/feedback", "mentoring/conversations/feedback"],
	["mentoring/profile", "profile/preferences"],
	["operations/admin/audit", "platform/audit/admin"],
	["operations/admin/instance", "operations/installation/admin"],
	["operations/admin/product-feedback", "operations/productfeedback/admin"],
	["operations/admin/research", "evaluation/studies/admin"],
	["operations/product-feedback", "operations/productfeedback"],
	["operations/public-usage", "operations/installation/public-usage"],
	["practices/admin/catalog", "learning/catalog/admin"],
	["practices/admin/practices", "learning/adoption/admin"],
	["practices/admin/practice-editor", "learning/material/admin"],
	["practices/practice-guidance", "learning/material/guidance"],
	["reviews/admin/practice-reviews", "reviews/runs/admin"],
	["reviews/admin/workflows", "reviews/workflows/admin"],
	["reviews/calibration", "evaluation/runs/calibration"],
	["reviews/live-review", "reviews/runs/live-review"],
	["reviews/my-reviews", "reviews/runs/mine"],
	["reviews/practice-focus", "reviews/checks/focus"],
	["reviews/practice-problems", "reviews/findings"],
	["reviews/practice-trace", "reviews/runs/trace"],
	["reviews/practices-across-the-workspace", "reviews/checks/workspace"],
	["reviews/standing", "reviews/checks/summary"],
	["reviews/workflow-picture", "reviews/runs/picture"],
	["site", "operations/installation/site"],
	["work", "context/queries"],
	["workspaces/admin/members", "organizations/membership/admin/members"],
	["workspaces/admin/onboarding", "organizations/membership/admin/onboarding"],
	["workspaces/admin", "organizations/workspaces/admin"],
	["workspaces/people", "organizations/membership/people"],
	["workspaces/onboarding", "organizations/membership/onboarding"],
	["workspaces", "organizations/workspaces"],
];

// Keep the author's toolkit together. Gradle emits its declarations from one source root.
const RUNTIME: Rules = [
	...["catalog", "contract", "graph", "author.ts", "loader.ts", "workflow.d.ts"].map(
		(name) => [name, `reviews/workflows/${name}`] as const,
	),
	...["decision", "design", "investigate", "parts", "review", "signals"].map(
		(name) => [`${name}.ts`, `reviews/runs/${name}.ts`] as const,
	),
	...["session", "session-model.ts", "personal", "together"].map(
		(name) => [name, `mentoring/sessions/${name}`] as const,
	),
	["reads.ts", "context/queries/reads.ts"],
	["calibration", "evaluation/runs/calibration"],
	["shared", "platform/runtime/shared"],
	...[
		"channel",
		"engine",
		"erasable",
		"images",
		"models",
		"registry",
		"schema",
		"start",
		"text",
		"transport",
	].map((name) => [`${name}.ts`, `platform/runtime/${name}.ts`] as const),
];

// ---------------------------------------------------------------------------------------------------------------------
// Fixed facts of the repository.
// ---------------------------------------------------------------------------------------------------------------------

const BASE = "de.tum.cit.aet.hephaestus";
const BASE_PATH = BASE.replaceAll(".", "/");
const FIXTURES = "server/application/src/test/resources/";
const TEST_DATA: Rules = [
	...PROVIDERS.map((tool) => [tool, "integrations/" + tool] as const),
	["outline-api", "integrations/outline/api"],
];
const SERVER_SOURCES = "server/application/src/";
const RESOURCE = /^server\/application\/src\/[a-zA-Z]+\/resources\/(.+)$/u;
const MAIN = `${SERVER_SOURCES}main/java/${BASE_PATH}/`;
const AREA_ROOT = "webapp/src/areas/";
const SELF = ["scripts/move-to-final-modules.ts", "scripts/move-to-final-modules.test.ts"];
/** Records of the past keep the names of their time. */
const HISTORY = [/^CHANGELOG\.md$/u, /^MIGRATION\.md$/u, /^docs\/decisions\//u, /^\.changeset\//u];
/** The build file of server/generated-clients names the packages of the generated clients, so it is not in this list. */
const GENERATED = [/(^|\/)pnpm-lock\.yaml$/u, /\.lockfile$/u, /(^|\/)routeTree\.gen\.ts$/u];
const TEXT =
	/\.(?:java|kt|kts|ts|tsx|mts|cts|js|jsx|mjs|cjs|json|jsonc|md|mdx|yml|yaml|xml|txt|tsv|csv|properties|toml|sql|sh|gradle|html|css|svg|graphql|graphqls|factories|imports|jfc|security)$|(?:^|\/)(?:CODEOWNERS|Dockerfile[^/]*|\.gitattributes|\.gitignore)$/u;
const RESOLVED_ENDINGS = [
	"",
	".ts",
	".tsx",
	".mts",
	".js",
	".jsx",
	".mjs",
	".css",
	".json",
	".mdx",
	".md",
	".svg",
];

const git = (root: string, ...args: string[]) =>
	execFileSync("git", args, { cwd: root, encoding: "utf8", maxBuffer: 1 << 30 });

// ---------------------------------------------------------------------------------------------------------------------
// The names of packages and areas.
// ---------------------------------------------------------------------------------------------------------------------

function longestFirst(rules: ReadonlyArray<readonly [string, string]>) {
	return [...rules].sort(([a], [b]) => b.length - a.length);
}

/** Maps a name of parts joined by {@code separator} through the rules. Returns the name itself if no rule matches. */
function mapped(
	name: string,
	rules: ReadonlyArray<readonly [string, string]>,
	separator: string,
): string {
	for (const [old, moved] of rules) {
		if (name === old) {
			return moved;
		}
		if (name.startsWith(old + separator)) {
			return moved + name.slice(old.length);
		}
	}
	return name;
}

const afterStepOne = (name: string) => mapped(name, longestFirst(TOP_MOVES), ".");
/**
 * An old package and its new name. The longest old name wins, and a package below it keeps its own last names.
 * Step 2 also knows each old package by the name that step 1 gave it, so it runs on a tree before or after step 1.
 */
const MAIN_PACKAGES: Rules = WITH_PARTS
	? [
			...PART_MOVES,
			...PART_MOVES.map(([old, moved]) => [afterStepOne(old), moved] as const).filter(
				([name, moved], index) => name !== PART_MOVES[index]?.[0] && name !== moved,
			),
		]
	: TOP_MOVES;
const PACKAGES: Rules = PRIVACY
	? [["accounts.privacy.spi", "platform.privacy.spi"], ...(ONLY_PRIVACY ? [] : MAIN_PACKAGES)]
	: MAIN_PACKAGES;
const AREAS: Rules = ONLY_PRIVACY
	? []
	: WITH_PARTS
		? [...AREA_PARTS, ...AREA_MOVES]
		: AREA_MOVES.slice(0, -1);
const PACKAGE_RULES = longestFirst(PACKAGES);
const AREA_RULES = longestFirst(AREAS);
const movedPackage = (name: string) => mapped(name, PACKAGE_RULES, ".");
function movedArea(name: string) {
	if (WITH_PARTS) {
		// Hooks and tests follow the screen that supplies their types.
		for (const [prefix, destination] of [
			["operations/lib/research-release", "evaluation/studies/lib/research-release"],
			[
				"accounts/hooks/use-organization-settings",
				"organizations/organization/hooks/use-organization-settings",
			],
			["accounts/hooks/use-restore-notice", "operations/recovery/hooks/use-restore-notice"],
			["accounts/lib/restore-notice", "operations/recovery/lib/restore-notice"],
			["operations/hooks/use-auth-audit-read", "platform/audit/hooks/use-auth-audit-read"],
			["operations/hooks/use-config-audit-read", "platform/audit/hooks/use-config-audit-read"],
			[
				"workspaces/hooks/use-get-started-state",
				"organizations/membership/hooks/use-get-started-state",
			],
			[
				"workspaces/hooks/use-workspace-invitation",
				"organizations/membership/hooks/use-workspace-invitation",
			],
		] as const) {
			if (name === prefix || name.startsWith(prefix + "."))
				return destination + name.slice(prefix.length);
		}
		const screen = /^(?<folder>[^/]+\/admin\/instance|accounts\/settings)\/(?<file>[^/]+)$/u.exec(
			name,
		)?.groups;
		if (screen?.file) {
			const stem = screen.file.replace(/[^a-z]/giu, "").toLowerCase();
			if (/^(?:instancerelease|releasecheck)/u.test(stem))
				return "operations/releases/admin/" + screen.file;
			if (/^(?:instanceemail|emailtest|lastemail)/u.test(stem))
				return "notifications/delivery/admin/" + screen.file;
			if (/^emailunsubscribe/u.test(stem)) return "notifications/subscriptions/" + screen.file;
			if (/^restorebarrier/u.test(stem)) return "operations/recovery/admin/" + screen.file;
			if (/^instanceoperator/u.test(stem)) return "operations/installation/admin/" + screen.file;
			if (/^recentauth/u.test(stem)) return "platform/audit/admin/" + screen.file;
		}
	}
	return mapped(name, AREA_RULES, "/");
}
/** The first names of the old packages that a rule moves. */
const OLD_TOPS = [...new Set(PACKAGES.map(([old]) => old.split(".")[0] ?? ""))];

function moduleOf(packageName: string) {
	return packageName.split(".")[0] ?? "";
}

// ---------------------------------------------------------------------------------------------------------------------
// The old tree.
// ---------------------------------------------------------------------------------------------------------------------

interface JavaFile {
	readonly file: string;
	readonly main: boolean;
	/** Relative to the base package, with dots. Empty for the base package. */
	readonly packageName: string;
	readonly type: string;
}

interface Tree {
	readonly root: string;
	readonly files: readonly string[];
	readonly java: readonly JavaFile[];
	/** Each old package of the server that a rule can name: it has a file, or a package below it has one. */
	readonly packages: ReadonlySet<string>;
	/** Each file and folder of the server resources, as the class path names it: "practices/catalog.yaml". */
	readonly resources: ReadonlySet<string>;
}

function readTree(root: string): Tree {
	const files = git(root, "ls-files", "-z").split("\0").filter(Boolean);
	const java: JavaFile[] = [];
	const packages = new Set<string>();
	const resources = new Set<string>();
	for (const file of files) {
		const resource = RESOURCE.exec(file)?.[1];
		for (let name = resource; name !== undefined && name !== "."; name = path.posix.dirname(name)) {
			resources.add(name);
		}
		const at = file.startsWith(SERVER_SOURCES) ? file.indexOf(`/${BASE_PATH}/`) : -1;
		if (at < 0) {
			continue;
		}
		const inside = file.slice(at + BASE_PATH.length + 2);
		const folder = path.posix.dirname(inside);
		const packageName = folder === "." ? "" : folder.replaceAll("/", ".");
		for (
			let name = packageName;
			name !== "";
			name = name.slice(0, Math.max(0, name.lastIndexOf(".")))
		) {
			packages.add(name);
		}
		if (file.endsWith(".java")) {
			java.push({
				file,
				main: file.startsWith(MAIN),
				packageName,
				type: path.posix.basename(file, ".java"),
			});
		}
	}
	return { root, files, java, packages, resources };
}

/** The new path of a tracked file, or the path itself. */
function movedFile(file: string): string {
	if (WITH_PARTS && file.startsWith(FIXTURES)) {
		return FIXTURES + mapped(file.slice(FIXTURES.length), TEST_DATA, "/");
	}
	if (WITH_PARTS && file.startsWith("runtime/src/")) {
		return "runtime/src/" + mapped(file.slice("runtime/src/".length), RUNTIME, "/");
	}
	if (file.startsWith(SERVER_SOURCES)) {
		const at = file.indexOf(`/${BASE_PATH}/`);
		if (at < 0) {
			return file;
		}
		const head = file.slice(0, at + BASE_PATH.length + 2);
		const inside = file.slice(head.length);
		const folder = path.posix.dirname(inside);
		if (folder === ".") {
			return file;
		}
		return `${head}${movedPackage(folder.replaceAll("/", ".")).replaceAll(".", "/")}/${path.posix.basename(inside)}`;
	}
	if (file.startsWith(AREA_ROOT)) {
		return AREA_ROOT + movedArea(file.slice(AREA_ROOT.length));
	}
	return file;
}

// ---------------------------------------------------------------------------------------------------------------------
// Names inside a text.
// ---------------------------------------------------------------------------------------------------------------------

/**
 * Rewrites a name that starts at an old package: {@code work.spi.ItemRef} or {@code work/spi/ItemRef.java}. It takes
 * the longest start that is a package of the old tree, so a class, a member or a file name stays behind it. A relative
 * name needs two names that are a package ({@code least}): "actions/checkout" is no package of the server.
 */
function movedName(tree: Tree, name: string, separator: string, least = 1): string {
	const parts = name.split(separator);
	for (let count = parts.length; count >= least; count--) {
		const packageName = parts.slice(0, count).join(".");
		if (!tree.packages.has(packageName)) {
			continue;
		}
		const moved = movedPackage(packageName);
		if (moved === packageName) {
			return name;
		}
		return [...moved.split("."), ...parts.slice(count)].join(separator);
	}
	return name;
}

const SEGMENT = "[A-Za-z_$][A-Za-z0-9_$]*";
const QUALIFIED = new RegExp(`${BASE.replaceAll(".", "\\.")}((?:\\.${SEGMENT})+)`, "gu");
const QUALIFIED_PATH = new RegExp(`${BASE_PATH}((?:/${SEGMENT})+)`, "gu");
// A relative name has an old first name and at least one more lower-case name. It does not continue a longer name:
// "hephaestus.connections.webhook" is a property. One or two dots in front are the pattern of an architecture rule.
const RELATIVE = new RegExp(
	`(?<![A-Za-z0-9_$/-])(?<dots>\\.{0,2})(?<![A-Za-z0-9_$/-]\\.{1,2})(?<name>(?:${OLD_TOPS.join("|")})(?:\\.[a-z_][a-z0-9_]*)+)(?![a-z0-9_-])`,
	"gu",
);
// The rest of the path is read too: "practices/catalog.yaml" is a file of the class path, not the package catalog.
const RELATIVE_PATH = new RegExp(
	`(?<![A-Za-z0-9_$./-])(?<name>(?:${OLD_TOPS.join("|")})(?:/[a-z_][a-z0-9_]*)+)(?![a-z0-9_-])(?<rest>[A-Za-z0-9_./-]*)`,
	"gu",
);

function withQualifiedNames(tree: Tree, text: string): string {
	return text
		.replace(QUALIFIED, (_, rest: string) => `${BASE}.${movedName(tree, rest.slice(1), ".")}`)
		.replace(
			QUALIFIED_PATH,
			(_, rest: string) => `${BASE_PATH}/${movedName(tree, rest.slice(1), "/")}`,
		);
}

function withRelativeNames(tree: Tree, text: string): string {
	return text
		.replace(RELATIVE, (whole, dots: string, name: string) => {
			const moved = movedName(tree, name, ".", 2);
			return moved === name ? whole : dots + moved;
		})
		.replace(RELATIVE_PATH, (whole, name: string, rest: string) =>
			tree.resources.has((name + rest).replace(/[./]+$/u, ""))
				? whole
				: movedName(tree, name, "/", 2) + rest,
		);
}

/** Applies {@code change} to the string literals and the comments of Java or TypeScript source, not to its code. */
function inWordsOfSource(text: string, change: (words: string) => string): string {
	return text.replace(
		/"(?:[^"\\\n]|\\.)*"|'(?:[^'\\\n]|\\.)*'|`(?:[^`\\]|\\.)*`|\/\*[\s\S]*?\*\/|\/\/[^\n]*/gu,
		(words) => change(words),
	);
}

// ---------------------------------------------------------------------------------------------------------------------
// Spring Modulith: named interfaces and allowed dependencies.
// ---------------------------------------------------------------------------------------------------------------------

const NAMED_INTERFACE =
	/@(?:org\.springframework\.modulith\.)?NamedInterface\b(?:\s*\((?<args>[^)]*)\))?/gu;
const APPLICATION_MODULE =
	/@(?:org\.springframework\.modulith\.)?ApplicationModule\b\s*\((?:[^()"]|"[^"]*")*\)\s*\n?/u;

function namedInterfaces(source: string, fallback: string): string[] {
	const names: string[] = [];
	for (const match of source.matchAll(NAMED_INTERFACE)) {
		const quoted = [...(match.groups?.args ?? "").matchAll(/"([^"]+)"/gu)].map(
			([, name]) => name ?? "",
		);
		names.push(...(quoted.length > 0 ? quoted : [fallback]));
	}
	return names;
}

interface OldModule {
	readonly name: string;
	readonly allowed: readonly string[];
}

function oldModules(tree: Tree): OldModule[] {
	const modules: OldModule[] = [];
	for (const { file, main, packageName, type } of tree.java) {
		if (!main || type !== "package-info" || packageName.includes(".") || packageName === "") {
			continue;
		}
		const declaration = APPLICATION_MODULE.exec(
			readFileSync(path.join(tree.root, file), "utf8"),
		)?.[0];
		if (declaration === undefined) {
			continue;
		}
		const list =
			/allowedDependencies\s*=\s*\{(?<list>[^}]*)\}/u.exec(declaration)?.groups?.list ?? "";
		modules.push({
			name: packageName,
			allowed: [...list.matchAll(/"([^"]+)"/gu)].map(([, entry]) => entry ?? ""),
		});
	}
	return modules;
}

interface Exposure {
	/** Old module and interface name, joined by "::", to the new modules that declare it after the move. */
	readonly targets: ReadonlyMap<string, ReadonlySet<string>>;
	/** New qualified type or package, to the names of the interfaces that expose it. */
	readonly names: ReadonlyMap<string, ReadonlySet<string>>;
}

function exposure(tree: Tree): Exposure {
	const targets = new Map<string, Set<string>>();
	const names = new Map<string, Set<string>>();
	for (const { file, main, packageName, type } of tree.java) {
		if (!main || packageName === "") {
			continue;
		}
		const source = readFileSync(path.join(tree.root, file), "utf8");
		if (!source.includes("NamedInterface")) {
			continue;
		}
		const moved = movedPackage(packageName);
		const declared = namedInterfaces(source, packageName.split(".").at(-1) ?? "");
		const key = type === "package-info" ? moved : `${moved}.${type}`;
		for (const name of declared) {
			const target = `${moduleOf(packageName)}::${name}`;
			targets.set(target, (targets.get(target) ?? new Set()).add(moduleOf(moved)));
			names.set(key, (names.get(key) ?? new Set()).add(name));
		}
	}
	return { targets, names };
}

/** The name of the interface that an old base package gets when it is no longer the base package of a module. */
function interfaceOfOldBase(oldModule: string): string | undefined {
	const moved = movedPackage(oldModule);
	return moved.includes(".") ? moved.split(".").at(-1) : undefined;
}

/** The entries that replace one entry of an old list of allowed dependencies. */
function movedDependency(entry: string, exposed: Exposure): string[] {
	const [oldModule = "", name] = entry.split("::").map((part) => part.trim());
	if (name === undefined) {
		const moved = movedPackage(oldModule);
		const named = interfaceOfOldBase(oldModule);
		return [named === undefined ? moved : `${moduleOf(moved)}::${named}`];
	}
	if (name.startsWith("*")) {
		return [`${moduleOf(movedPackage(oldModule))}::${name}`];
	}
	const modules = exposed.targets.get(`${oldModule}::${name}`);
	return modules === undefined
		? [`${moduleOf(movedPackage(oldModule))}::${name}`]
		: [...modules].map((module) => `${module}::${name}`);
}

interface Imports {
	/** New module of the user, new module of the used type, and how often. */
	readonly counts: Map<string, number>;
	readonly examples: Map<string, Map<string, Set<string>>>;
	/** The dependencies that the imports of each new module need. */
	readonly needed: Map<string, Set<string>>;
	/** The uses of a type that no interface exposes, for each pair of modules. */
	readonly unexposed: Map<string, Map<string, Set<string>>>;
}

/** Reads the imports of the main code and names each side with its new name. */
function imports(tree: Tree, exposed: Exposure, groupOf: (newName: string) => string): Imports {
	const counts = new Map<string, number>();
	const examples = new Map<string, Map<string, Set<string>>>();
	const needed = new Map<string, Set<string>>();
	const unexposed = new Map<string, Map<string, Set<string>>>();
	const add = (
		into: Map<string, Map<string, Set<string>>>,
		pair: string,
		used: string,
		user: string,
	) => {
		const byType = into.get(pair) ?? new Map<string, Set<string>>();
		into.set(pair, byType.set(used, (byType.get(used) ?? new Set()).add(user)));
	};
	for (const { file, main, packageName, type } of tree.java) {
		if (!main || packageName === "") {
			continue;
		}
		const user = `${movedPackage(packageName)}.${type}`;
		const source = readFileSync(path.join(tree.root, file), "utf8");
		for (const [, , name = ""] of source.matchAll(
			new RegExp(`^import\\s+(static\\s+)?${BASE.replaceAll(".", "\\.")}\\.([\\w.]+);`, "gmu"),
		)) {
			const parts = name.split(".");
			const lower = parts.findIndex((part) => /^[A-Z]/u.test(part));
			if (lower <= 0) {
				continue;
			}
			const usedPackage = movedPackage(parts.slice(0, lower).join("."));
			const used = `${usedPackage}.${parts[lower]}`;
			const [from, to] = [groupOf(user), groupOf(used)];
			if (from === to) {
				continue;
			}
			const pair = `${from} -> ${to}`;
			counts.set(pair, (counts.get(pair) ?? 0) + 1);
			add(examples, pair, used, user);
			if (moduleOf(user) === moduleOf(used)) {
				continue;
			}
			const names = new Set([
				...(exposed.names.get(used) ?? []),
				...(exposed.names.get(usedPackage) ?? []),
			]);
			const module = moduleOf(used);
			const grants = needed.get(moduleOf(user)) ?? new Set<string>();
			needed.set(moduleOf(user), grants);
			if (names.size > 0) {
				for (const interfaceName of names) {
					grants.add(`${module}::${interfaceName}`);
				}
			} else if (usedPackage === module) {
				grants.add(module);
			} else {
				add(unexposed, `${moduleOf(user)} -> ${module}`, used, user);
			}
		}
	}
	return { counts, examples, needed, unexposed };
}

function declaration(displayName: string, allowed: readonly string[]) {
	const list =
		allowed.length === 0
			? "{}"
			: `{\n${allowed.map((entry) => `            "${entry}",\n`).join("")}        }`;
	return `@org.springframework.modulith.ApplicationModule(\n        displayName = "${displayName}",\n        allowedDependencies = ${list})\n`;
}

/** Writes the declaration of each new module and removes it from a package that is no longer the base of one. */
function declareModules(
	tree: Tree,
	old: readonly OldModule[],
	exposed: Exposure,
	needed: Imports["needed"],
	log: string[],
) {
	const newModules = new Set(
		tree.java
			.filter(({ main, packageName }) => main && packageName !== "")
			.map(({ packageName }) => moduleOf(movedPackage(packageName))),
	);
	for (const module of [...newModules].sort()) {
		const fromOld = old.filter(({ name }) => moduleOf(movedPackage(name)) === module);
		const allowed = new Set<string>(needed.get(module) ?? []);
		for (const { allowed: entries } of fromOld) {
			for (const entry of entries) {
				for (const moved of movedDependency(entry, exposed)) {
					allowed.add(moved);
				}
			}
		}
		const list = [...allowed].filter((entry) => entry.split("::")[0] !== module).sort();
		const file = path.join(tree.root, MAIN, module, "package-info.java");
		const packageLine = `package ${BASE}.${module};`;
		if (!existsSync(file)) {
			const text = `/** ${DISPLAY_NAMES[module] ?? module}. */\n${declaration(DISPLAY_NAMES[module] ?? module, list)}@org.jspecify.annotations.NullMarked\n${packageLine}\n`;
			writeFileSync(file, text);
			log.push(`declared the new module ${module} with ${list.length} allowed dependencies`);
			continue;
		}
		const text = readFileSync(file, "utf8");
		const existing = APPLICATION_MODULE.exec(text)?.[0];
		const displayName =
			/displayName\s*=\s*"([^"]*)"/u.exec(existing ?? "")?.[1] ?? DISPLAY_NAMES[module] ?? module;
		const annotation = declaration(displayName, list);
		const next =
			existing === undefined
				? text.replace(/^(?=(?:@[\w.]+(?:\([^)]*\))?\s*\n)*package )/mu, annotation)
				: text.replace(existing, annotation);
		if (next !== text) {
			writeFileSync(file, next);
		}
	}
	for (const { name } of old) {
		const named = interfaceOfOldBase(name);
		if (named === undefined) {
			continue;
		}
		const file = path.join(
			tree.root,
			MAIN,
			movedPackage(name).replaceAll(".", "/"),
			"package-info.java",
		);
		const text = readFileSync(file, "utf8");
		const next = text.replace(
			APPLICATION_MODULE,
			`@org.springframework.modulith.NamedInterface("${named}")\n`,
		);
		writeFileSync(file, next);
		log.push(
			`${name} is no module any more: its base package is the interface ${moduleOf(movedPackage(name))}::${named}`,
		);
	}
}

// ---------------------------------------------------------------------------------------------------------------------
// The text of one file.
// ---------------------------------------------------------------------------------------------------------------------

/** Puts the imports of each block in the order of the formatter: by the code units of the name. */
function withSortedImports(source: string): string {
	return source.replace(/(?:^import [^\n]+;\n)+/gmu, (block) => {
		const lines = [...new Set(block.trimEnd().split("\n"))];
		const key = (line: string) => line.replace(/^import (?:static )?/u, "").replace(/;$/u, "");
		return `${lines.sort((a, b) => (key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0)).join("\n")}\n`;
	});
}

/** {@code product}: also after "product/", where Storybook files the stories of an area. */
function withMovedAreas(text: string, product = false): string {
	const after = product
		? /(?<=(?:areas|product)\/)[\w.-]+(?:\/[\w.-]+)*/gu
		: /(?<=areas\/)[\w.-]+(?:\/[\w.-]+)*/gu;
	return text.replace(after, (name) => {
		const moved = movedArea(name);
		return moved === name && name.includes("/")
			? movedArea(name.split("/")[0] ?? "") + name.slice(name.indexOf("/"))
			: moved;
	});
}

const dashed = (area: string) => area.replaceAll("/", "-");
const OLD_AREAS = AREAS.map(([old]) => dashed(old))
	.sort((a, b) => b.length - a.length)
	.join("|");
/** A story id starts with the folders of its file: "product-work-workpage--default", or the same without "product-" in a quoted id. */
const STORY_ID = new RegExp(
	`(?<=product-)(?:${OLD_AREAS})(?=-)|(?<=['"\`])(?:${OLD_AREAS})(?=-[a-z0-9-]*--[a-z0-9-]+['"\`])`,
	"gu",
);

function withMovedStoryIds(text: string): string {
	return text.replace(STORY_ID, (old) =>
		dashed(AREAS.find(([area]) => dashed(area) === old)?.[1] ?? old),
	);
}

/** Rewrites each quoted path that starts at the folder of the file, if the file or what it names has moved. */
function withMovedRelativePaths(
	text: string,
	oldFile: string,
	newFile: string,
	tracked: ReadonlySet<string>,
	folders: ReadonlySet<string>,
): string {
	const oldFolder = path.posix.dirname(oldFile);
	const newFolder = path.posix.dirname(newFile);
	return text.replace(
		/(?<quote>['"`])(?<spec>\.\.?\/[^'"`\s]+)\k<quote>/gu,
		(whole, quote: string, spec: string) => {
			const [target = "", ...rest] = spec.split(/(?=[?#])/u);
			const oldTarget = path.posix.normalize(path.posix.join(oldFolder, target));
			const known =
				RESOLVED_ENDINGS.some((ending) => tracked.has(oldTarget + ending)) ||
				folders.has(oldTarget);
			if (!known) {
				return whole;
			}
			const ending = RESOLVED_ENDINGS.find((candidate) => tracked.has(oldTarget + candidate)) ?? "";
			const movedTarget =
				folders.has(oldTarget) && !tracked.has(oldTarget + ending)
					? movedFolder(oldTarget)
					: movedFile(oldTarget + ending).slice(0, ending === "" ? undefined : -ending.length);
			if (oldFolder === newFolder && oldTarget === movedTarget) return whole;
			let next = path.posix.relative(newFolder, movedTarget) || ".";
			if (
				newFile.startsWith("webapp/src/") &&
				next.startsWith("../") &&
				movedTarget.startsWith(AREA_ROOT)
			) {
				next = "@/" + movedTarget.slice("webapp/src/".length);
			} else if (!/^\.{1,2}(?:\/|$)/u.test(next)) {
				next = `./${next}`;
			}
			if (target.endsWith("/") && !next.endsWith("/")) {
				next += "/";
			}
			const nextSpec = next + rest.join("");
			return nextSpec === spec ? whole : quote + nextSpec + quote;
		},
	);
}

function movedFolder(folder: string): string {
	return path.posix.dirname(movedFile(`${folder}/x`));
}

/** The old modules that move as a whole: no rule takes a package out of them, so each has one new name. */
const WHOLE = OLD_TOPS.filter(
	(top) =>
		movedPackage(top) !== top &&
		PACKAGES.filter(([old]) => old === top || old.startsWith(`${top}.`)).length === 1,
);
/** A string that is one such module and nothing else, as a test writes it: BASE_PACKAGE + ".work..". */
const WHOLE_MODULE = new RegExp(`"\\.(${WHOLE.join("|")})((?:\\.\\.?)?)"`, "gu");

function rewritten(
	tree: Tree,
	file: string,
	newFile: string,
	text: string,
	tracked: ReadonlySet<string>,
	folders: ReadonlySet<string>,
	exposed: Exposure,
): string {
	let next = withQualifiedNames(tree, text);
	const source = /\.(?:java|kt|kts|ts|tsx|mts|cts|js|jsx|mjs|cjs)$/u.test(file);
	const webSource = file.startsWith("webapp/src/");
	if (!webSource) {
		next = source
			? inWordsOfSource(next, (words) => withRelativeNames(tree, words))
			: withRelativeNames(tree, next);
	}
	// In source, "workspaces::lock" outside a string is a method reference of a variable, not an interface of a module.
	const withInterfaces = (words: string) =>
		words.replace(
			new RegExp(`(?<![\\w:.-])(${OLD_TOPS.join("|")})(\\s*::\\s*)([a-z][\\w-]*|\\*\\*?)`, "gu"),
			(whole, oldModule: string, colons: string, name: string) => {
				const [first = whole] = movedDependency(`${oldModule}::${name}`, exposed);
				return first.replace("::", colons);
			},
		);
	next = source ? inWordsOfSource(next, withInterfaces) : withInterfaces(next);
	if (file.endsWith(".java") && WHOLE.length > 0) {
		next = next.replace(
			WHOLE_MODULE,
			(whole, top: string, tail: string) => `".${movedPackage(top)}${tail}"`,
		);
	}
	if (ONLY_PRIVACY) return file.endsWith(".java") && next !== text ? withSortedImports(next) : next;
	next = withMovedAreas(next, file.startsWith("webapp/"));
	if (WITH_PARTS) {
		if (file.includes("/src/test/") && file.endsWith(".java")) {
			next = next
				.replace(
					/(?<=src\/test\/resources\/)(?:github|gitlab|figma|outline-api|outline|slack)\b/gu,
					(name) => mapped(name, TEST_DATA, "/"),
				)
				.replace(
					/(?<="\/?)(?:github|gitlab|figma|outline-api|outline|slack)\/(?=[^"\n]+\.json")|(?<=(?:ClassPathResource|getResourceAsStream)\("\/?)(?:github|gitlab|figma|outline-api|outline|slack)\/(?=")/gu,
					(name) => mapped(name, TEST_DATA, "/"),
				);
		}
		const runtime =
			file === "runtime/build.ts" ||
			file === "runtime/package.json" ||
			file === "server/application/build.gradle.kts";
		const pattern = runtime
			? /(?<=#src\/|\bruntime\/src\/|["' ]src\/)[\w.-]+(?:\/[\w.-]+)*/gu
			: /(?<=#src\/|\bruntime\/src\/)[\w.-]+(?:\/[\w.-]+)*/gu;
		next = next
			.replace(pattern, (name) => mapped(name, RUNTIME, "/"))
			.replaceAll(
				"runtime/src/{contract,catalog,graph}",
				"runtime/src/reviews/workflows/{contract,catalog,graph}",
			);
		if (file.startsWith("runtime/")) {
			next = withMovedRelativePaths(next, file, newFile, tracked, folders);
		}
	}
	if (file.startsWith("webapp/")) {
		next = withMovedStoryIds(next);
		next = withMovedRelativePaths(next, file, newFile, tracked, folders);
	}
	return file.endsWith(".java") && next !== text ? withSortedImports(next) : next;
}

// ---------------------------------------------------------------------------------------------------------------------
// What the script cannot decide.
// ---------------------------------------------------------------------------------------------------------------------

const GONE = OLD_TOPS.filter((top) => movedPackage(top) !== top);

/**
 * The lines that still name an old module in a form that has no single new name. A person decides them. A bare word
 * such as "work" counts only where the architecture rules and the gates keep their lists of modules.
 */
function unrecognized(file: string, text: string): string[] {
	if (
		!/^(?:server\/|scripts\/|docs\/(?:admin|contributor)\/|\.github\/|webapp\/(?:tools|\.storybook)\/)/u.test(
			file,
		) ||
		SELF.includes(file)
	) {
		return [];
	}
	if (!GONE.length) {
		return text
			.split("\n")
			.flatMap((line, index) =>
				/\baccounts[./]privacy[./]spi\b/u.test(line)
					? [file + ":" + String(index + 1) + ": " + line.trim().slice(0, 160)]
					: [],
			);
	}
	const tops = GONE.join("|");
	const lists =
		/\/architecture\/|^scripts\/check-(?:module-borders|webapp-areas|architecture-debt)\.ts$|package-info\.java$/u.test(
			file,
		);
	const bare = lists ? `"(?:${tops})"|"(?:${tops})\\\\t|^(?:${tops})\\t|` : "";
	const forms = new RegExp(
		`${bare}"\\.\\.?(?:${tops})(?:\\.\\.?)?"|"(?:${tops})\\.\\.?"|\\b(?:${tops})\\\\\\\\?\\.[a-z]|(?<![\\w/.-])(?:${tops})::`,
		"u",
	);
	const lines: string[] = [];
	text.split("\n").forEach((line, index) => {
		if (forms.test(line)) {
			lines.push(`${file}:${index + 1}: ${line.trim().slice(0, 160)}`);
		}
	});
	return lines;
}

// ---------------------------------------------------------------------------------------------------------------------
// The three commands.
// ---------------------------------------------------------------------------------------------------------------------

function plan(tree: Tree) {
	const counts = new Map<string, number>();
	for (const { packageName } of tree.java) {
		if (packageName === "") {
			continue;
		}
		const moved = movedPackage(packageName);
		const rule = PACKAGE_RULES.find(
			([old]) => packageName === old || packageName.startsWith(`${old}.`),
		);
		const key =
			rule === undefined ? `${moduleOf(packageName)} (stays)` : `${rule[0]} -> ${rule[1]}`;
		counts.set(key, (counts.get(key) ?? 0) + 1);
		void moved;
	}
	for (const [key, count] of [...counts].sort()) {
		console.log(`${String(count).padStart(5)}  ${key}`);
	}
}

function contextPart(name: string): string {
	const parts = name.split(".");
	if (parts[0] !== NAMES.context) {
		return parts[0] ?? "";
	}
	if (parts[1] !== NAMES.integrations) {
		return `${parts[0]}.${parts[1]}`;
	}
	return /^[a-z]/u.test(parts[2] ?? "") && parts[2] !== "calls"
		? `${parts[0]}.${parts[1]}.${parts[2]}`
		: `${parts[0]}.${parts[1]}`;
}

function printImports(tree: Tree) {
	const exposed = exposure(tree);
	for (const [title, groupOf] of [
		["modules", moduleOf],
		["parts of Context", contextPart],
	] as const) {
		const { counts, examples } = imports(tree, exposed, groupOf);
		console.log(`\n# Imports between the ${title} (main code)`);
		for (const [pair, count] of [...counts].sort()) {
			const [from = "", to = ""] = pair.split(" -> ");
			if (
				title === "parts of Context" &&
				!(from.startsWith(NAMES.context) && to.startsWith(NAMES.context))
			) {
				continue;
			}
			const back = counts.get(`${to} -> ${from}`);
			console.log(
				`${String(count).padStart(6)}  ${pair}${back === undefined ? "" : `   (back: ${back})`}`,
			);
			if (back !== undefined && count <= back && count <= 60) {
				for (const [used, users] of [...(examples.get(pair) ?? [])].sort(
					([, a], [, b]) => b.size - a.size,
				)) {
					console.log(`          ${used} <- ${[...users].sort().join(", ")}`);
				}
			}
		}
	}
	const { unexposed } = imports(tree, exposed, moduleOf);
	console.log("\n# Uses across a border of a type that no named interface exposes (types, uses)");
	for (const [pair, byType] of [...unexposed].sort()) {
		console.log(
			`${String(byType.size).padStart(6)} ${String([...byType.values()].reduce((sum, users) => sum + users.size, 0)).padStart(6)}  ${pair}`,
		);
	}
}

function apply(
	root: string,
	tree: Tree,
	say: (line: string) => void = console.log,
	changedFiles?: ReadonlySet<string>,
) {
	if (!changedFiles && git(root, "status", "--porcelain").trim() !== "") {
		console.error(
			"The tree has uncommitted changes. Commit them first: the move must be one commit of its own.",
		);
		process.exit(2);
	}
	const log: string[] = [];
	const moves = tree.files
		.map((file) => [file, movedFile(file)] as const)
		.filter(([file, moved]) => file !== moved);
	const taken = new Map<string, string>();
	const clashes: string[] = [];
	for (const file of tree.files) {
		const moved = movedFile(file);
		const first = taken.get(moved);
		if (first !== undefined) {
			clashes.push(`${first} and ${file} -> ${moved}`);
		}
		taken.set(moved, file);
	}
	if (clashes.length > 0) {
		console.error(`Two files would get one name:\n${clashes.join("\n")}`);
		process.exit(2);
	}
	const old = oldModules(tree);
	const exposed = exposure(tree);
	const needed =
		moves.length === 0 ? new Map<string, Set<string>>() : imports(tree, exposed, moduleOf).needed;
	const tracked = new Set(tree.files);
	const folders = new Set<string>();
	for (const file of tree.files) {
		for (
			let folder = path.posix.dirname(file);
			folder !== ".";
			folder = path.posix.dirname(folder)
		) {
			folders.add(folder);
		}
	}
	// Every new text is ready before the first file changes, so a fault leaves the tree as it was.
	const open: string[] = [];
	const texts = new Map<string, string>();
	for (const file of tree.files) {
		if (changedFiles && !changedFiles.has(file) && !file.endsWith("/package-info.java")) continue;
		const full = path.join(tree.root, file);
		if (
			SELF.includes(file) ||
			[...HISTORY, ...GENERATED].some((pattern) => pattern.test(file)) ||
			!existsSync(full)
		) {
			continue;
		}
		const text = readFileSync(full, "utf8");
		if (text.includes("\0")) {
			continue;
		}
		// A file without a known ending can name a class for a loader, as each file in META-INF/services does. Only a
		// name that starts at the base package is certain there.
		const known = TEXT.test(file);
		if (!known && !text.includes(BASE) && !text.includes(BASE_PATH)) {
			continue;
		}
		const next = known
			? rewritten(tree, file, movedFile(file), text, tracked, folders, exposed)
			: withQualifiedNames(tree, text);
		if (next !== text) {
			texts.set(file, next);
		}
		open.push(...unrecognized(movedFile(file), next));
	}
	const changed = texts.size;
	if (changedFiles) {
		for (const file of changedFiles) {
			if (!tracked.has(file)) rmSync(path.join(root, movedFile(file)), { force: true });
		}
		for (const file of tree.files) {
			if (!changedFiles.has(file) && !file.endsWith("/package-info.java")) continue;
			const dest = path.join(root, movedFile(file));
			mkdirSync(path.dirname(dest), { recursive: true });
			copyFileSync(path.join(tree.root, file), dest);
			const next = texts.get(file);
			if (next !== undefined) writeFileSync(dest, next);
		}
	} else {
		for (const [file, next] of texts) {
			writeFileSync(path.join(root, file), next);
		}
		for (const [file, newFile] of moves) {
			mkdirSync(path.dirname(path.join(root, newFile)), { recursive: true });
			renameSync(path.join(root, file), path.join(root, newFile));
		}

		for (const folder of [...new Set(moves.map(([file]) => path.posix.dirname(file)))].sort(
			(a, b) => b.length - a.length,
		)) {
			for (let empty = folder; empty.includes("/"); empty = path.posix.dirname(empty)) {
				try {
					rmdirSync(path.join(root, empty));
				} catch {
					break;
				}
			}
		}
	}
	if (moves.length > 0) {
		declareModules({ ...tree, root }, old, exposed, needed, log);
	}
	say(`moved ${moves.length} files, rewrote ${changed} files`);
	for (const line of log) {
		say(line);
	}
	if (open.length > 0) {
		say(
			`\nNot recognized: ${open.length} lines name an old module in a form without one new name. Decide each:`,
		);
		for (const line of open) {
			say(`  ${line}`);
		}
	}
}

/** Keep merge resolutions by moving each recorded tree and preserving all parent links. */
function carry(root: string, before: string, moved: string) {
	if (git(root, "status", "--porcelain").trim())
		throw new Error("Commit the changes before carry.");
	const old = git(root, "rev-parse", "HEAD").trim();
	const base = git(root, "merge-base", old, before).trim();
	const join = git(root, "rev-parse", "--verify", moved + "^{commit}").trim();
	const branch = git(root, "rev-parse", "--abbrev-ref", "HEAD").trim();
	const kept = "refs/keep/before-the-move/" + (branch === "HEAD" ? old : branch + "/" + old);
	git(root, "update-ref", kept, old);
	console.log("Saved the original tip at " + kept);
	const commits = git(root, "rev-list", "--reverse", "--topo-order", "--parents", base + ".." + old)
		.split("\n")
		.filter(Boolean);
	const commitOf = (tree: string, parents: string[], from: string) => {
		const [name, email, date, ...message] = git(
			root,
			"show",
			"--no-patch",
			"--format=format:%an%n%ae%n%aI%n%B",
			from,
		).split("\n");
		return execFileSync(
			"git",
			["commit-tree", "-S", tree, ...parents.flatMap((parent) => ["-p", parent])],
			{
				cwd: root,
				encoding: "utf8",
				input: message.join("\n"),
				env: {
					...process.env,
					GIT_AUTHOR_NAME: name,
					GIT_AUTHOR_EMAIL: email,
					GIT_AUTHOR_DATE: date,
				},
			},
		).trim();
	};
	mkdirSync(path.join(root, ".context"), { recursive: true });
	const scratch = mkdtempSync(path.join(root, ".context", "carry-"));
	const source = path.join(scratch, "source");
	const target = path.join(scratch, "target");
	const temporary: string[] = [];
	const mappedCommits = new Map<string, string>([[base, join]]);
	let tip = join;
	try {
		for (const folder of [source, target]) {
			git(root, "worktree", "add", "--quiet", "--detach", folder, base);
			temporary.push(folder);
		}
		const writeTree = (folder: string) => {
			git(folder, "add", "--all");
			return git(folder, "write-tree").trim();
		};
		apply(target, readTree(target), () => {});
		const movedBase = writeTree(target);
		console.log("Moved base tree " + movedBase);
		const joinTree = git(root, "rev-parse", join + "^{tree}").trim();
		let previous = base;
		let packages = readTree(source).packages;
		for (const [index, line] of commits.entries()) {
			const [commit, ...parents] = line.split(" ");
			if (!commit) throw new Error("Missing commit");
			const updatedParents = parents.map((parent) => {
				const updated = mappedCommits.get(parent);
				if (updated) return updated;
				// A merged line can have branched before the common base.
				git(root, "merge-base", "--is-ancestor", parent, base);
				return join;
			});
			const changed = new Set(
				git(root, "diff", "--name-only", "--no-renames", "-z", previous, commit)
					.split("\0")
					.filter(Boolean),
			);
			git(source, "checkout", "--quiet", "--detach", commit);
			const input = readTree(source);
			// A merge can add or remove a package without changing a test that names it.
			// Re-evaluate those references whenever their longest package prefix changes.
			const changedPackages = [...packages.symmetricDifference(input.packages)];
			packages = input.packages;
			if (changedPackages.length && commit !== old) {
				const patterns = changedPackages
					.flatMap((name) => [name, name.replaceAll(".", "/")])
					.join("\n");
				const matches = spawnSync("git", ["grep", "-z", "-l", "-F", "--cached", "-f", "-"], {
					cwd: source,
					input: patterns + "\n",
					encoding: "utf8",
					maxBuffer: 1 << 28,
				});
				if (matches.error) throw matches.error;
				if (matches.status !== 0 && matches.status !== 1) throw new Error(matches.stderr);
				for (const file of matches.stdout.split("\0")) if (file) changed.add(file);
			}
			// Resolve every resource path, relative import and interface again at the actual tip.
			const full = commit === old;
			const folder = full ? source : target;
			apply(folder, input, () => {}, full ? undefined : changed);
			const tree = writeTree(folder);
			// A lane can have commits that both introduce and resolve a conflict. Never silently drop a resolution.
			const result =
				joinTree === movedBase
					? tree
					: git(root, "merge-tree", "--write-tree", "--merge-base=" + movedBase, join, tree).trim();
			tip = commitOf(result, updatedParents, commit);
			mappedCommits.set(commit, tip);
			previous = commit;
			console.log(
				`${index + 1}/${commits.length} ${commit.slice(0, 12)} -> ${tip.slice(0, 12)} tree ${tree}`,
			);
		}
	} finally {
		for (const folder of temporary) git(root, "worktree", "remove", "--force", folder);
		rmdirSync(scratch);
	}
	if (git(root, "status", "--porcelain").trim() || git(root, "rev-parse", "HEAD").trim() !== old)
		throw new Error("The original checkout changed. Moved tip: " + tip);
	git(root, "switch", "--quiet", "--detach", tip);
	console.log("Moved tip " + tip + ". The original branch is unchanged.");
}
const root = git(process.cwd(), "rev-parse", "--show-toplevel").trim();
const tree = readTree(root);
const command = process.argv[2] ?? "apply";
if (command === "plan") {
	plan(tree);
} else if (command === "imports") {
	printImports(tree);
} else if (command === "apply") {
	apply(root, tree);
	if (WITH_PARTS)
		console.log(
			"After repairs run node scripts/move-to-final-modules.ts verify on the build host.",
		);
} else if (command === "verify") {
	execFileSync(
		"./gradlew",
		[":application:integrationTest", "--tests", "*.NotificationSubscriptionIntegrationTest"],
		{
			cwd: path.join(root, "server"),
			stdio: "inherit",
		},
	);
} else if (command === "carry" && process.argv[3] !== undefined && process.argv[4] !== undefined) {
	carry(root, process.argv[3], process.argv[4]);
} else {
	console.error(
		"Use: node scripts/move-to-final-modules.ts [plan | imports | apply | carry <join before the move> <moved join>] [--parts]",
	);
	process.exit(64);
}
