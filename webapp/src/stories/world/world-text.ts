import type { Random } from "./world-random";
import type { Role, Tool } from "./world-types";

// Every name, title and sentence here is invented. No entry names a real person, project or address.

export interface CastEntry {
	name?: string;
	login: string;
	role: Role;
	/** The handle in Slack, where it differs from the login. */
	chat?: string;
	/** The tools where this person has an account. Absent: every tool of the project. */
	only?: readonly Tool[];
	noAvatar?: boolean;
}

/** The 45 people and bots of the project. Students of the course come on top. */
export const CAST: readonly CastEntry[] = [
	{ name: "Ilse Brandvold", login: "ilse-brandvold", role: "maintainer", chat: "ilse" },
	{ name: "Tomasz Wieczorek", login: "twieczorek", role: "maintainer", chat: "tomasz.w" },
	{ name: "Nomvula Khoza-Bergström", login: "nomvula-kb", role: "maintainer" },
	{ name: "Rafael Quintanilha", login: "rquintanilha", role: "maintainer", chat: "rafa" },
	{ name: "Aoife Ní Dhomhnaill", login: "aoife-nd", role: "core" },
	{ name: "Bashir Entezari", login: "bentezari", role: "core" },
	{ name: "Chidi Okwuosa", login: "chidi-o", role: "core", chat: "chidi" },
	{ name: "Dagny Solheim", login: "dagnys", role: "core" },
	{ name: "Emre Yalçınkaya", login: "emre-yalcinkaya", role: "core" },
	{ name: "Frieda Oltmanns", login: "foltmanns", role: "core" },
	{ login: "kelpforest", role: "core", chat: "kelp" },
	{ name: "Hoang Minh Chau", login: "hmchau", role: "core" },
	{ name: "Ingrid", login: "ingrid-codes", role: "regular" },
	{ name: "Jonas Achterberg", login: "jachterberg", role: "regular" },
	{ name: "Kalinda Warrimoo", login: "kalinda-w", role: "regular" },
	{ name: "Lucía Etxeberria", login: "lucia-etx", role: "regular" },
	{ name: "Mattias Ögren", login: "mogren", role: "regular" },
	{ name: "Nadir Benchekroun", login: "nadir-b", role: "regular" },
	{ name: "海野 汐里", login: "shiori-umino", role: "regular" },
	{ name: "Oluwaseyi Adebanjo-Fairweather", login: "oluwaseyi-adebanjo-fwr", role: "regular" },
	{ login: "m4rsh", role: "regular", noAvatar: true },
	{ name: "Petra Vondráčková", login: "pvondrackova", role: "regular" },
	{ name: "Quentin Lasserre", login: "qlasserre", role: "occasional" },
	{ name: "Rosalind", login: "rosalind-tidepool", role: "occasional" },
	{ name: "Sione Tuilagi-Marsh", login: "sione-tm", role: "occasional" },
	{ name: "Teodora Ilieva", login: "tilieva", role: "occasional", only: ["GITHUB"] },
	{ login: "saltmarsh-dev", role: "occasional", only: ["GITHUB"], noAvatar: true },
	{ name: "Ulrich", login: "ulli", role: "occasional", only: ["GITHUB"] },
	{ name: "Vikram Seshadri", login: "vseshadri", role: "occasional", only: ["GITHUB"] },
	{ name: "Wanjiru Kamau", login: "wanjiru-k", role: "occasional", only: ["GITHUB"] },
	{ login: "x-anemone", role: "occasional", only: ["GITHUB"] },
	{ name: "Yevhen Drozdenko", login: "ydrozdenko", role: "newcomer" },
	{ name: "Zainab Al-Farouqi", login: "zainab-af", role: "newcomer" },
	{ name: "Anselm Brückner", login: "abrueckner", role: "newcomer" },
	{ name: "Bao Thi Lan", login: "baothilan", role: "newcomer", only: ["GITHUB", "SLACK"] },
	{ name: "Catalina Riquelme", login: "criquelme", role: "newcomer", only: ["GITHUB", "SLACK"] },
	{ name: "Dr. Henrike von Löwenstein-Aschenbach", login: "hvla", role: "tutor", chat: "henrike" },
	{ name: "Idris Montclair", login: "imontclair", role: "tutor" },
	{ name: "Jorunn Skaget", login: "jskaget", role: "tutor", only: ["GITLAB", "SLACK", "OUTLINE"] },
	{ name: "Marit (design)", login: "marit-draws", role: "regular", only: ["FIGMA", "SLACK"] },
	{ name: "depbot", login: "depbot[bot]", role: "bot", only: ["GITHUB"] },
	{ name: "Review Assistant", login: "review-assistant[bot]", role: "bot", only: ["GITHUB"] },
	{ login: "tidewater-ci[bot]", role: "bot", only: ["GITHUB", "SLACK"], noAvatar: true },
	{
		name: "Translation Sync",
		login: "tidewater-translation-sync-automation-production[bot]",
		role: "automation",
		only: ["GITHUB"],
		noAvatar: true,
	},
	{ name: "release-bot", login: "release-bot", role: "automation", only: ["GITHUB", "SLACK"] },
];

export const STUDENT_FIRST_NAMES = [
	"Alina",
	"Benedikt",
	"Carla",
	"Deniz",
	"Elif",
	"Fabian",
	"Greta",
	"Hannes",
	"Isabel",
	"Jannik",
	"Katarzyna",
	"Lorenz",
	"Mira",
	"Nils",
	"Oksana",
	"Paul",
	"Rania",
	"Sven",
	"Thuy",
	"Valentina",
	"Wei",
	"Xaver",
	"Yasmin",
	"Zoran",
] as const;
export const STUDENT_LAST_NAMES = [
	"Achleitner",
	"Bozkurt",
	"Czerny",
	"Dimitrova",
	"Eberhardt",
	"Fiedler",
	"Grabowski",
	"Haidari",
	"Ivanković",
	"Jablonski",
	"Kreutzer",
	"Lindqvist",
	"Mahlangu",
	"Nowak",
	"Obermaier",
	"Petrenko",
	"Reinholt",
	"Sandoval",
	"Tran",
	"Uzun",
	"Vogelsang",
	"Weidinger",
] as const;

export const TEAM_PROJECTS = [
	"harbor-watch",
	"tide-table",
	"buoy-board",
	"salt-log",
	"pier-planner",
	"storm-notes",
	"current-map",
	"gull-tracker",
	"lighthouse-desk",
	"anchor-list",
	"reef-report",
	"delta-dashboard-for-the-regional-flood-warning-office",
] as const;

const AREAS = [
	"ingest",
	"scheduler",
	"gauge registry",
	"alerting",
	"export",
	"auth",
	"dashboard",
	"map view",
	"station page",
	"retention",
	"webhooks",
	"search",
	"calibration",
	"tide prediction",
	"importer",
] as const;
const SCOPES = [
	"ingest",
	"api",
	"ui",
	"cli",
	"helm",
	"docs",
	"sdk",
	"alerts",
	"auth",
	"deps",
] as const;
const THINGS = [
	"a dry-run flag",
	"pagination",
	"a retry with backoff",
	"station groups",
	"CSV export",
	"an audit entry",
	"keyboard navigation",
	"a health endpoint",
	"per-station time zones",
	"a rate limit",
	"dark mode tokens",
	"bulk import",
	"an empty state",
	"OpenTelemetry spans",
] as const;
const BUGS = [
	"a race",
	"an off-by-one error",
	"a memory leak",
	"duplicate rows",
	"a wrong time zone",
	"a broken link",
	"a flaky retry",
	"a null reference",
	"a stale cache entry",
	"double submits",
] as const;
const CONDITIONS = [
	"a station has no readings",
	"the gauge reports out of order",
	"the token expired",
	"two imports run at once",
	"the list is empty",
	"the name contains a slash",
	"the browser is offline",
	"the batch is larger than 10,000 rows",
	"daylight saving time ends",
] as const;
const SYMBOLS = [
	"StationRepository.findNearest",
	"useGaugeReadings",
	"parse_tide_table",
	"RetentionJob",
	"AlertRule#matches",
	"tw export --since",
	"GaugeClient.stream()",
	"ReadingBatchWriter",
] as const;
const DEPENDENCIES = [
	"vite",
	"typescript",
	"pydantic",
	"postgresql driver",
	"@tanstack/react-query",
	"ruff",
	"org.testcontainers:postgresql",
	"actions/checkout",
	"helm/kind-action",
	"protobuf",
	"zod",
] as const;
const TYPES = ["feat", "fix", "chore", "docs", "refactor", "test", "ci", "perf"] as const;

function version(random: Random): string {
	return `${random.int(1, 9)}.${random.int(0, 30)}.${random.int(0, 12)}`;
}

/** Pull request titles: a third conventional, a seventh dependency bumps, a third with code in backticks. */
export function pullRequestTitle(random: Random, byBot: boolean): string {
	if (byBot) {
		const dependency = random.pick(DEPENDENCIES);
		return random.chance(0.5)
			? `Bump ${dependency} from ${version(random)} to ${version(random)}`
			: `chore(deps): update dependency ${dependency} to v${version(random)}`;
	}
	const area = random.pick(AREAS);
	const symbol = `\`${random.pick(SYMBOLS)}\``;
	const plain = random.pick([
		() => `Add ${random.pick(THINGS)} to ${area}`,
		() => `Fix ${random.pick(BUGS)} in ${area} when ${random.pick(CONDITIONS)}`,
		() => `Remove the deprecated ${area} settings`,
		() => `${symbol} no longer fails when ${random.pick(CONDITIONS)}`,
		() => `Speed up ${area} for stations with many readings`,
		() => `Document how to run ${area} locally`,
		() => `Move ${area} to ${symbol}`,
		() => `Show ${random.pick(THINGS)} on the ${area} page`,
		() => `Update ${area}`,
		() =>
			`Handle the case where ${random.pick(CONDITIONS)} and ${random.pick(CONDITIONS)} in ${area}, ${random.pick(AREAS)} and ${random.pick(AREAS)}`,
		() => `WIP ${area}`,
		() => `Revert "Add ${random.pick(THINGS)} to ${area}"`,
	])();
	if (random.chance(0.36)) {
		const phrase = plain.charAt(0).toLowerCase() + plain.slice(1);
		return `${random.pick(TYPES)}(${random.pick(SCOPES)}): ${phrase}`;
	}
	return plain;
}

export function issueTitle(random: Random): string {
	const area = random.pick(AREAS);
	return random.pick([
		() => `${area}: ${random.pick(BUGS)} when ${random.pick(CONDITIONS)}`,
		() => `Feature request: ${random.pick(THINGS)} for ${area}`,
		() => `[Bug] ${area} shows ${random.pick(BUGS)}`,
		() => `Flaky test: \`${random.pick(SYMBOLS)}Test\``,
		() => `How do I configure ${area} behind a proxy?`,
		() => `${area} is slow`,
		() => `🐛 ${area} crashes when ${random.pick(CONDITIONS)}`,
		() => `Tracking: move ${area} to the new ${random.pick(AREAS)} model`,
		() => `Fehlermeldung in ${area} ist nicht übersetzt (Zeitüberschreitung)`,
		() => `ドキュメントの「${area}」の章が古い`,
		() =>
			`java.lang.IllegalStateException: Reading batch 4f9c01 for station NORDHAVN-EAST-PIER-17 could not be committed because ${random.pick(CONDITIONS)} (attempt 3 of 3) at org.example.tidewater.ingest.ReadingBatchWriter.commit(ReadingBatchWriter.java:214) at org.example.tidewater.ingest.IngestLoop.run(IngestLoop.java:88), since the upgrade to ${version(random)}`,
		() => `Docs: the ${area} page links to a removed section`,
	])();
}

const STUDENT_FEATURES = [
	"login screen",
	"station list",
	"map",
	"alert form",
	"profile page",
	"CSV upload",
	"dark mode",
	"sprint 3 backend",
	"notifications",
	"search bar",
	"settings",
	"onboarding",
] as const;

/** Student merge requests: short, in GitLab's own shapes, often careless. */
export function mergeRequestTitle(random: Random): string {
	const feature = random.pick(STUDENT_FEATURES);
	return random.pick([
		() => `Resolve "Add ${feature}"`,
		() => `Draft: ${feature}`,
		() => `feature/${feature.replaceAll(" ", "-")}`,
		() => `Fix ${feature}`,
		() => "final changes",
		() => "fix",
		() => `Merge branch 'main' into feature/${feature.replaceAll(" ", "-")}`,
		() => `Add ${feature} and tests`,
		() => `Sprint ${random.int(1, 6)}: ${feature}`,
		() =>
			`Resolve "${feature} does not work on small screens and the tutor asked us to fix it before the review"`,
	])();
}

export function studentIssueTitle(random: Random): string {
	const feature = random.pick(STUDENT_FEATURES);
	return random.pick([
		() => `Add ${feature}`,
		() => `As a harbor master I want a ${feature} so that I can plan my day`,
		() => `${feature} bug`,
		() => `Prepare the demo for sprint ${random.int(1, 6)}`,
		() => `Write tests for ${feature}`,
	])();
}

const THREAD_OPENERS = [
	"Is anybody else seeing the ingest tests time out on main?",
	"Quick question: where do the station fixtures live now?",
	"I would like a second pair of eyes on the retention change before Thursday.",
	"The nightly import took four hours. Yesterday it took twenty minutes.",
	"Can we agree on one name for the gauge groups? We have three.",
	"Heads up: I am rebasing the map branch Do not push to it.",
	"Does the CLI still support the old config file?",
	"First contribution here. Is the setup guide current?",
	"The docs build is red since the last merge.",
	"Who can review the helm chart this week?",
	"Release notes draft is in the wiki. Add your changes.",
	"Team 7 cannot push to their project. Any idea?",
	"ok",
	"Reminder: sprint review on Friday, 14:00. Each team has ten minutes and shows the running application, not slides. Test the projector connection before your slot and bring the list of merged work.",
] as const;
const THREAD_REPLIES = [
	"Yes, same here since this morning.",
	"Looking into it.",
	"I can take a look after lunch.",
	"That is the cache again, I think.",
	"Fixed on main.",
	"+1",
	"Thanks!",
	"Can you share the run?",
	"It works for me on a fresh clone.",
	"I opened an issue for it.",
	"Let us talk about it in the sync.",
	"Reverting for now.",
	"Done.",
	"👍",
	"I do not think that is the cause: the same test passed with the old driver, and the timing only changed after we split the batches.",
] as const;

export function threadOpener(random: Random): string {
	return random.pick(THREAD_OPENERS);
}
const REPLY_STARTS = [
	"I looked at the run:",
	"From the log:",
	"Checked on staging:",
	"On my machine:",
	"After the rebase:",
	"With the old driver:",
	"On the pier gauges:",
	"In the last nightly:",
	"With a fresh database:",
	"On the release branch:",
	"After clearing the cache:",
	"With two workers:",
	"In the importer:",
	"On the station page:",
	"With the new index:",
	"In the export job:",
	"After the restart:",
	"With debug logging on:",
	"On the small data set:",
	"In the scheduler:",
] as const;
const REPLY_ENDS = [
	"it passes now.",
	"the same error, ten minutes later.",
	"nothing unusual.",
	"it only fails on the second try.",
	"the numbers match again.",
	"I see a timeout before the first query.",
	"it takes twice as long as last week.",
	"the batch is written, and the count is off by one.",
	"no change.",
	"I cannot reproduce it.",
	"it is green, I do not know why.",
	"the migration did not run.",
	"one test is skipped, the rest pass.",
	"memory stays flat.",
	"the first request is slow, the next are fine.",
	"it fails only with the large fixture.",
	"the lock is held for the whole import.",
	"two readings are missing.",
	"it works when I run it alone.",
	"the alert fires once, as it should.",
] as const;

/** The replies of one thread: no text comes twice. */
export function threadReplies(random: Random, count: number): string[] {
	const short: string[] = [...THREAD_REPLIES];
	for (let index = short.length - 1; index > 0; index -= 1) {
		const other = random.int(0, index);
		const kept = short[index] ?? "";
		short[index] = short[other] ?? "";
		short[other] = kept;
	}
	const turn = random.int(0, REPLY_STARTS.length - 1);
	const texts: string[] = [];
	// A short reply about every third time, a longer one in between.
	for (let index = 0, long = 0; index < count; index += 1) {
		const brief = index % 3 === 0 ? short.pop() : undefined;
		if (brief === undefined) {
			const start = REPLY_STARTS[(turn + long) % REPLY_STARTS.length] ?? "";
			const end =
				REPLY_ENDS[(long + Math.floor(long / REPLY_STARTS.length)) % REPLY_ENDS.length] ?? "";
			texts.push(`${start} ${end}`);
			long += 1;
		} else {
			texts.push(brief);
		}
	}
	return texts;
}

export const DOCUMENT_TITLES = [
	"How we release",
	"Architecture overview",
	"Ingest pipeline",
	"Runbook: ingest is behind",
	"Runbook: database failover",
	"Onboarding for new contributors",
	"Review guidelines",
	"RFC: station groups",
	"RFC: one retention policy",
	"Meeting notes",
	"Roadmap",
	"Decision: drop the legacy importer",
	"Glossary",
	"Security contact and disclosure",
	"Course handbook",
	"Sprint review checklist",
	"Grading rubric (staff only)",
	"Team handbook",
	"Release 3.0 checklist",
	"Postmortem: readings lost during the ingest outage",
	"Untitled",
	"API style guide",
	"Testing strategy",
	"Translation guide",
] as const;

export const BOARD_TITLES = [
	"Release 3.0 retro",
	"Station page: user flow",
	"Roadmap workshop",
	"Incident timeline",
	"Onboarding journey",
	"Sprint 1 planning",
	"Sprint 2 retro",
	"Sprint 3 retro",
	"Architecture sketch",
	"Brainstorm: alerts",
	"Team 4: user story map",
	"Kickoff",
] as const;

export const STICKY_TEXTS = [
	"Reviews wait too long",
	"Smaller pull requests",
	"Flaky tests cost us a day",
	"Docs were ready on time",
	"Who owns the importer?",
	"Release checklist worked",
	"Pair on the first issue",
	"Alert when ingest is behind",
	"Too many meetings",
	"Good: demo every sprint",
	"Unclear acceptance criteria",
	"Thanks for the fast hotfix",
] as const;

export const LABELS = [
	{ name: "bug", color: "d73a4a" },
	{ name: "enhancement", color: "a2eeef" },
	{ name: "good first issue", color: "7057ff" },
	{ name: "dependencies", color: "0366d6" },
	{ name: "ready for review", color: "0e8a16" },
	{ name: "needs changes", color: "e99695" },
	{ name: "ingest", color: "c5def5" },
	{ name: "ui", color: "bfdadc" },
	{ name: "documentation", color: "0075ca" },
	{ name: "priority: high", color: "b60205" },
	{ name: "blocked", color: "000000" },
	{ name: "component: tide prediction service", color: "fbca04" },
	{ name: "status: waiting for the reporter's answer", color: "ededed" },
	{ name: "release: 3.0", color: "5319e7" },
	{ name: "🔥 hotfix", color: "b60205" },
	{ name: "stale", color: "ffffff" },
] as const;

export const CHECK_NAMES = [
	"build",
	"lint",
	"unit tests",
	"integration tests (postgres 17)",
	"e2e / chromium",
	"e2e / firefox",
	"docs build",
	"helm lint",
	"license check",
	"codeql",
	"coverage",
	"container image / linux-arm64",
	"container image / linux-amd64",
	"sdk-python (3.12)",
	"sdk-python (3.13)",
	"sdk-typescript",
	"migration check",
	"bundle size",
] as const;

export function paragraph(random: Random, sentences: number): string {
	const parts: string[] = [];
	for (let index = 0; index < sentences; index += 1) {
		parts.push(
			random.pick([
				() =>
					`This changes ${random.pick(AREAS)} so that it holds when ${random.pick(CONDITIONS)}.`,
				() => `Before, ${random.pick(SYMBOLS)} returned ${random.pick(BUGS)}.`,
				() =>
					`I tested it with ${random.int(2, 40)} stations and a batch of ${random.int(1, 90)},000 rows.`,
				() => `The ${random.pick(AREAS)} page now shows ${random.pick(THINGS)}.`,
				() => "Open question: do we need a migration for existing installations?",
				() => `See the discussion about ${random.pick(AREAS)} from last week.`,
			])(),
		);
	}
	return parts.join(" ");
}
