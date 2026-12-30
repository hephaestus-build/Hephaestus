import type { Random } from "./world-random";
import { CAST, type CastEntry, STUDENT_FIRST_NAMES, STUDENT_LAST_NAMES } from "./world-text";
import {
	LAST_WEEK,
	need,
	type Role,
	TOOLS,
	type Tool,
	type WorldPerson,
	type WorldPlace,
} from "./world-types";

/** The cast of the small world: two maintainers, two of the core, one of each other kind, two bots. */
const SMALL_CAST = new Set([0, 1, 4, 5, 12, 22, 31, 40, 41]);

// A few people do most of the work. The spread inside a role comes on top.
const ROLE_WEIGHT: Record<Role, number> = {
	maintainer: 12,
	core: 7,
	regular: 2.5,
	occasional: 0.4,
	newcomer: 1.5,
	tutor: 1,
	student: 1,
	bot: 9,
	automation: 2,
};
const KIND: Partial<Record<Role, WorldPerson["kind"]>> = { bot: "BOT", automation: "AUTOMATION" };

function activeWeeks(entry: CastEntry, index: number, random: Random): [number, number] {
	if (entry.role === "newcomer") {
		// Most came with the contributor sprint, one came last month.
		return [index === 35 ? 22 : random.int(6, 8), LAST_WEEK];
	}
	if (entry.role === "occasional") {
		const first = random.int(0, 22);
		return [first, random.chance(0.6) ? first : Math.min(LAST_WEEK, first + random.int(1, 3))];
	}
	return [entry.role === "tutor" ? 8 : 0, LAST_WEEK];
}

function castPerson(entry: CastEntry, index: number, random: Random): WorldPerson {
	const handles: Partial<Record<Tool, string>> = {};
	for (const tool of entry.only ?? TOOLS) {
		handles[tool] = tool === "SLACK" ? (entry.chat ?? entry.login) : entry.login;
	}
	const kind = KIND[entry.role] ?? "PERSON";
	const [activeFrom, activeTo] = activeWeeks(entry, index, random);
	return {
		id: index + 1,
		name: entry.name,
		role: entry.role,
		kind,
		handles,
		hasAvatar: entry.noAvatar !== true,
		activeFrom,
		activeTo,
		shown: "NOT_ASKED",
		outside: entry.role === "occasional" || entry.role === "newcomer",
		weight: ROLE_WEIGHT[entry.role] * (kind === "PERSON" ? random.logNormal(1, 0.7) : 1),
	};
}

function teamSize(teamIndex: number): number {
	if (teamIndex === 4) {
		return 2;
	}
	return teamIndex % 5 === 0 ? 4 : 3;
}

function student(
	id: number,
	teamPlaceId: string,
	teamIndex: number,
	member: number,
	random: Random,
): WorldPerson {
	const first = random.pick(STUDENT_FIRST_NAMES);
	const last = random.pick(STUDENT_LAST_NAMES);
	const login =
		`${first}.${last}`.toLowerCase().replaceAll(/[^a-z.]/gu, "") + (id % 7 === 0 ? String(id) : "");
	return {
		id,
		// A university's GitLab often shows the registered name, or only an account name.
		name: random.chance(0.85) ? `${first} ${last}` : undefined,
		role: "student",
		kind: "PERSON",
		handles: random.chance(0.5) ? { GITLAB: login, SLACK: first.toLowerCase() } : { GITLAB: login },
		hasAvatar: random.chance(0.3),
		activeFrom: member === 3 ? 11 : 9,
		// One student of the smallest team stopped after the winter break.
		activeTo: teamIndex === 4 && member === 1 ? 18 : LAST_WEEK,
		shown: "NOT_ASKED",
		outside: false,
		weight: random.logNormal(1, 0.8),
		teamPlaceId,
	};
}

const OFTEN = new Set(["core", "regular", "tutor"]);

/** Who chose to be shown to visitors. An automated account was never asked: the tools have no rule for it. */
function shownOf(person: WorldPerson, random: Random): WorldPerson["shown"] {
	if (person.kind !== "PERSON") {
		return "NOT_ASKED";
	}
	if (person.role === "maintainer") {
		return "YES";
	}
	return OFTEN.has(person.role)
		? random.byRoll(
				[
					[0.5, "YES"],
					[0.7, "NO"],
				],
				"NOT_ASKED",
			)
		: random.byRoll(
				[
					[0.12, "YES"],
					[0.22, "NO"],
				],
				"NOT_ASKED",
			);
}

export function buildPeople(
	root: Random,
	small: boolean,
	teamPlaceIds: readonly string[],
): WorldPerson[] {
	const random = root.fork("people");
	const people: WorldPerson[] = [];
	for (const [index, entry] of CAST.entries()) {
		if (!small || SMALL_CAST.has(index)) {
			people.push(castPerson(entry, index, random));
		}
	}
	const studentRandom = root.fork("students");
	let id = 101;
	for (const [teamIndex, teamPlaceId] of teamPlaceIds.entries()) {
		for (let member = 0; member < teamSize(teamIndex); member += 1) {
			people.push(student(id, teamPlaceId, teamIndex, member, studentRandom));
			id += 1;
		}
	}
	const asked = root.fork("shown");
	for (const person of people) {
		person.shown = shownOf(person, asked);
	}
	return people;
}

export function isActive(person: WorldPerson, week: number): boolean {
	if (week < person.activeFrom || week > person.activeTo) {
		return false;
	}
	return person.away === undefined || week < person.away[0] || week > person.away[1];
}

/** What each team reaches. The maintainers reach every repository of their organization. */
const TEAM_REPOSITORIES: Record<string, string[]> = {
	"gh:a@maintainers": [
		"tidewater",
		"tidewater-ui",
		"tidewater-docs",
		"tidewater-cli",
		"gauge-sdk-python",
		"gauge-sdk-typescript",
		"helm-charts",
		"tidewater-rfcs",
		".github",
	].map((name) => `gh:a/${name}`),
	"gh:a@ingest": ["gh:a/tidewater", "gh:a/helm-charts"],
	"gh:a@ui": ["gh:a/tidewater-ui"],
	"gh:a@ui/a11y": ["gh:a/tidewater-ui", "gh:a/tidewater-docs"],
	"gh:a@docs": ["gh:a/tidewater-docs", "gh:a/tidewater-rfcs"],
	"gh:a@sdk": ["gh:a/gauge-sdk-python", "gh:a/gauge-sdk-typescript", "gh:a/tidewater-cli"],
	"gh:a@sdk/python": ["gh:a/gauge-sdk-python"],
	"gh:a@sdk/typescript": ["gh:a/gauge-sdk-typescript"],
	"gh:a@release-managers": ["gh:a/tidewater", "gh:a/tidewater-ui", "gh:a/helm-charts"],
	"gh:a@contributors": ["gh:a/tidewater-rfcs"],
	"gh:b@plugin-authors": ["gh:b/harbor-plugins", "gh:b/tide-predict-experiments"],
	"gh:b@labs-admins": ["gh:b/security-advisories", "gh:b/legacy-importer"],
};

export const humansOn = (people: readonly WorldPerson[], tool: Tool): WorldPerson[] =>
	people.filter((person) => person.kind === "PERSON" && person.handles[tool] !== undefined);

export function byLogin(people: readonly WorldPerson[], login: string): WorldPerson | undefined {
	return people.find((person) => Object.values(person.handles).includes(login));
}

/** Who is in which GitHub team and course team. One team has nobody, one has nearly everybody. */
export function fillTeams(
	people: readonly WorldPerson[],
	places: ReadonlyMap<string, WorldPlace>,
	teamPlaceIds: readonly string[],
): void {
	const github = humansOn(people, "GITHUB").filter((person) => person.role !== "student");
	const withRole = (...roles: Role[]) => github.filter((person) => roles.includes(person.role));
	const core = withRole("core");
	const members: Record<string, WorldPerson[]> = {
		"gh:a@maintainers": withRole("maintainer"),
		"gh:a@ingest": withRole("maintainer", "core").filter((_, index) => index % 2 === 0),
		"gh:a@ui": withRole("core", "regular").filter((_, index) => index % 3 === 0),
		"gh:a@ui/a11y": withRole("regular").slice(0, 2),
		"gh:a@docs": withRole("regular", "tutor").filter((_, index) => index % 4 === 1),
		"gh:a@sdk": core.slice(1, 5),
		"gh:a@sdk/python": core.slice(1, 3),
		"gh:a@sdk/typescript": core.slice(3, 4),
		"gh:a@release-managers": withRole("maintainer").slice(0, 2),
		"gh:a@contributors": github.filter((person) => !person.outside),
		"gh:b@plugin-authors": withRole("regular", "occasional").filter((_, index) => index % 2 === 0),
		"gh:b@labs-admins": withRole("maintainer").slice(0, 1),
	};
	for (const [key, list] of Object.entries(members)) {
		const team = places.get(key);
		if (team !== undefined) {
			team.memberIds = list.map((person) => person.id);
			team.repositoryIds = (TEAM_REPOSITORIES[key] ?? []).filter((id) => places.has(id));
		}
	}
	for (const teamPlaceId of teamPlaceIds) {
		need(places.get(teamPlaceId), "team project").memberIds = people
			.filter((person) => person.teamPlaceId === teamPlaceId)
			.map((person) => person.id);
	}
}
