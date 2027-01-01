import { describe, expect, it } from "vitest";
import { factsOf } from "@/domain/people/structure";
import { groupKey } from "@/integrations/gitlab/people";
import { exampleReference } from "@/stories/integrations/test-data";
import { directoryOf } from "@/stories/people-fixtures";

const organization = (id: string) => ({ id, name: id, login: id, membersVisible: true });
const group = (id: string, parentGroupId?: string) => ({
	id,
	name: id,
	parentGroupId,
	membersVisible: true,
});
const account = {
	key: "source/actor?1",
	reference: exampleReference({
		provider: "GITHUB",
		kind: "USER",
		id: "123",
		title: "Sam Park",
		nativeLabel: "sam",
		host: "github.com",
	}),
	automated: false,
};
const labAccount = {
	...account,
	reference: exampleReference({ provider: "GITLAB", kind: "USER", id: "42", title: "Sam Park" }),
};
const member = { key: "member/1", name: "Sam Park", member: { id: "12" }, accounts: [account] };
const owner = { name: "Owner" };

describe("People directory", () => {
	it("keeps a member and a visible account when no tool gives a structure", () => {
		const data = directoryOf({}, [
			{ key: "member/12", name: " ", member: { id: "12" }, accounts: [] },
			{ key: "bot", name: "Build bot", accounts: [{ ...account, automated: true }] },
			{
				key: "unlinked",
				name: "Selected name",
				avatarUrl: "https://example.org/a.png",
				accounts: [account],
			},
		]);
		expect(data.people).toMatchObject([
			{ id: "member/12", accountId: "12", name: "Unnamed member", accounts: [] },
			{
				id: "unlinked",
				name: "Selected name",
				avatarUrl: "https://example.org/a.png",
				accounts: [{ key: account.key, structures: [] }],
			},
		]);
		expect(data.structures).toStrictEqual([]);
	});

	it("keeps the keys of a member in three organizations and an unlinked namesake", () => {
		const directory = directoryOf(
			{
				github: {
					organizations: ["alpha", "beta", "gamma"].map(organization),
					teams: [],
					repositories: [],
				},
			},
			[
				member,
				{
					key: "other",
					name: "Sam Park",
					accounts: [
						{
							...account,
							key: "different",
							reference: exampleReference({
								provider: "GITHUB",
								kind: "USER",
								id: "42",
								nativeLabel: "sam",
								title: "Sam Park",
								host: "git.example.org",
							}),
						},
					],
				},
			],
			{
				github: [
					{
						personKey: member.key,
						accountKey: account.key,
						organizations: ["alpha", "beta", "gamma"].map((id) => ({ id, role: owner })),
						teams: [],
					},
				],
			},
			"12",
		);
		expect(directory.people.map((row) => row.isYou)).toStrictEqual([true, false]);
		expect(directory.people.map((row) => row.id)).toStrictEqual(["member/1", "other"]);
		expect(directory.people[0]?.accounts).toMatchObject([
			{
				key: "source/actor?1",
				structures: ["alpha", "beta", "gamma"].map((id) => `github.organization.${id}`),
				host: undefined,
			},
		]);
		expect(directory.people[1]?.accounts[0]?.host).toBe("git.example.org");
		expect(directory.structures.map((root) => root.members[0]?.roleName)).toStrictEqual([
			"Owner",
			"Owner",
			"Owner",
		]);
	});

	it("builds GitHub's tree from its own lists: teams under their parent, repositories in both", () => {
		const { structures } = directoryOf(
			{
				github: {
					organizations: [{ ...organization("1"), name: "Atlas", server: "git.example.org" }],
					teams: [
						{ id: "9", name: "API", organizationId: "1", parentTeamId: "5", membersVisible: true },
						{
							id: "5",
							name: "Platform",
							organizationId: "1",
							membersVisible: false,
							hidden: true,
						},
						{ id: "7", name: "Orphan", organizationId: "404", membersVisible: true },
					],
					repositories: [
						{ id: "r2", name: "zeta", organizationId: "1", teamIds: ["9"] },
						{ id: "r1", name: "alpha", organizationId: "1", teamIds: [], url: "javascript:1" },
						{ id: "r3", name: "own", teamIds: [] },
					],
				},
			},
			[],
		);
		const [atlas, orphan] = structures;
		expect(structures.map((root) => root.key)).toStrictEqual([
			"github.organization.1",
			"github.team.7",
		]);
		expect(atlas).toMatchObject({ kind: "ORGANIZATION", host: "git.example.org" });
		expect(atlas?.mark).toBeDefined();
		expect(orphan?.mark).toBeDefined();
		expect(atlas?.holds).toStrictEqual([
			{ key: "github.repository.r1", name: "alpha", href: undefined },
			{ key: "github.repository.r2", name: "zeta", href: undefined },
		]);
		const platform = atlas?.children[0];
		expect(platform).toMatchObject({ key: "github.team.5", membersVisible: false, hidden: true });
		expect(platform?.children[0]).toMatchObject({ key: "github.team.9", kind: "TEAM" });
		expect(platform?.children[0]?.holds.map((held) => held.name)).toStrictEqual(["zeta"]);
	});

	it("keeps a GitLab invitation distinct from direct membership and an unknown origin", () => {
		const data = directoryOf(
			{ gitlab: { groups: ["visitors", "lab", "other"].map((id) => group(id)), projects: [] } },
			[{ key: "account:42", name: "Sam Park", accounts: [labAccount] }],
			{
				gitlab: [
					{
						personKey: "account:42",
						accountKey: labAccount.key,
						groups: [
							{ id: "visitors", origin: "DIRECT" },
							{ id: "lab", origin: "INVITED", fromGroupId: "visitors" },
							{ id: "other" },
						],
					},
				],
			},
		);
		expect(data.people[0]?.accountId).toBeUndefined();
		const members = new Map(data.structures.map((root) => [root.name, root.members[0]]));
		expect(members.get("visitors")).toMatchObject({ origin: "DIRECT", from: undefined });
		expect(members.get("lab")).toMatchObject({ origin: "INVITED", from: "visitors" });
		expect(members.get("other")).toStrictEqual({
			person: "account:42",
			origin: undefined,
			roleName: undefined,
			from: undefined,
			expiresAt: undefined,
		});
	});

	it("takes an inherited membership from the members of the chosen group, once", () => {
		const structures = {
			gitlab: {
				groups: [group("nested", "parent"), group("parent")],
				projects: [{ id: "p", name: "cluster", groupId: "nested" }],
			},
		};
		const row = { key: "other", name: "Sam Park", accounts: [labAccount] };
		const chosen = factsOf(
			"gitlab.group.nested",
			[
				{
					person: row,
					memberships: [
						{
							accountKey: labAccount.key,
							role: { name: "Developer" },
							origin: "INHERITED",
							fromGroupId: "parent",
							expiresAt: new Date(2027, 5, 30),
						},
					],
				},
			],
			groupKey,
		);
		const read = [
			{
				personKey: row.key,
				accountKey: labAccount.key,
				groups: [{ id: "nested", origin: "DIRECT" }],
			},
		];
		const data = directoryOf(structures, [row], { chosen, gitlab: read });
		const nested = data.structures[0]?.children[0];
		expect(nested?.kind).toBe("SUBGROUP");
		expect(nested?.holds.map((held) => held.name)).toStrictEqual(["cluster"]);
		expect(nested?.members).toStrictEqual([
			{
				person: "other",
				roleName: "Developer",
				origin: "INHERITED",
				from: "parent",
				expiresAt: "30 June 2027",
			},
		]);
		const limited = directoryOf(
			{
				gitlab: {
					groups: [group("nested", "parent"), { ...group("parent"), membersVisible: false }],
					projects: [],
				},
			},
			[row],
			{ chosen },
		);
		expect(limited.structures[0]).toMatchObject({
			name: "parent",
			membersVisible: false,
			members: [],
		});
		expect(limited.structures[0]?.children[0]?.members[0]).toMatchObject({
			origin: "INHERITED",
			from: undefined,
		});
	});

	it("does not display removed accounts, an unknown id, or a different tool’s membership", () => {
		const removed = { ...account, reference: { ...account.reference, availability: "REMOVED" } };
		const data = directoryOf(
			{
				github: {
					organizations: [{ ...organization("gamma"), membersVisible: false }],
					teams: [],
					repositories: [],
				},
				gitlab: { groups: [group("beta")], projects: [] },
			},
			[member, { key: "removed", name: "Sam Park", accounts: [removed] }],
			{
				github: [
					{
						personKey: member.key,
						accountKey: account.key,
						organizations: [{ id: "gamma" }, { id: "unknown" }],
						teams: [],
					},
				],
				gitlab: [{ personKey: member.key, accountKey: account.key, groups: [{ id: "beta" }] }],
			},
		);
		expect(data.people.map((row) => row.id)).toStrictEqual(["member/1"]);
		expect(data.structures.map((root) => root.name)).toStrictEqual(["gamma", "beta"]);
		expect(data.structures.flatMap((root) => root.members)).toStrictEqual([]);
		expect(data.people[0]?.accounts[0]?.structures).toStrictEqual([]);
	});
});
