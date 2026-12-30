import { describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";
import { directoryData } from "./directory";

function place(key: string, kind: string, provider = "GITHUB") {
	return {
		key,
		kind,
		membersVisible: true,
		tool: provider,
		reference: exampleReference({ provider, kind, id: key, title: key }),
	};
}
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
	places: ["alpha", "beta", "gamma"].map((placeKey) => ({ placeKey, role: "ADMIN" })),
};
const member = {
	key: "member/1",
	name: "Sam Park",
	member: { id: "12" },
	accounts: [account],
};
describe("People directory", () => {
	it("keeps a member and a visible account in All connections when no roster is visible", () => {
		const data = directoryData({ tools: [], places: [] }, [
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
				accounts: [{ key: account.key, places: [] }],
			},
		]);
		expect(data.places).toStrictEqual([]);
	});

	it("keeps the keys of a member in three organizations and an unlinked namesake", () => {
		const directory = directoryData(
			{
				tools: [
					{
						key: "GITHUB",
						placeKinds: [{ code: "ORGANIZATION", roles: [{ code: "ADMIN", name: "Owner" }] }],
					},
				],
				places: ["alpha", "beta", "gamma"].map((key) => place(key, "ORGANIZATION")),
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
							places: [],
						},
					],
				},
			],
			"12",
		);
		expect(directory.people.map((row) => row.isYou)).toStrictEqual([true, false]);
		expect(directory.people.map((row) => row.id)).toStrictEqual(["member/1", "other"]);
		expect(directory.people[0]?.accounts).toMatchObject([
			{ key: "source/actor?1", places: ["alpha", "beta", "gamma"], host: undefined },
		]);
		expect(directory.people[1]?.accounts[0]?.host).toBe("git.example.org");
		expect(directory.places.map((root) => root.members[0]?.roleName)).toStrictEqual([
			"Owner",
			"Owner",
			"Owner",
		]);
	});
	it("keeps a GitLab invitation distinct from direct membership and an unknown origin", () => {
		const places = ["visitors", "lab", "other"].map((key) => place(key, "GROUP", "GITLAB"));
		const data = directoryData({ tools: [], places }, [
			{
				key: "account:42",
				name: "Sam Park",
				accounts: [
					{
						...account,
						reference: exampleReference({
							provider: "GITLAB",
							kind: "USER",
							id: "42",
							title: "Sam Park",
						}),
						places: [
							{ placeKey: "visitors", origin: "DIRECT" },
							{ placeKey: "lab", origin: "INVITED", grantedBy: "visitors" },
							{ placeKey: "other", role: null, origin: null, grantedBy: null, expiresAt: null },
						],
					},
				],
			},
		]);
		expect(data.people[0]?.accountId).toBeUndefined();
		expect(data.places.map((root) => root.members[0])).toMatchObject([
			{ origin: "DIRECT", from: undefined },
			{ origin: "INVITED", from: "visitors" },
			{ origin: undefined, roleName: undefined, from: undefined, expiresAt: undefined },
		]);
	});
	it("keeps a visible parent without revealing the source of a grant through a restricted roster", () => {
		const group = place("parent", "GROUP", "GITLAB");
		const child = { ...place("nested", "SUBGROUP", "GITLAB"), parentKey: "parent" };
		const row = {
			key: "other",
			name: "Sam Park",
			accounts: [
				{
					...account,
					reference: exampleReference({
						provider: "GITLAB",
						kind: "USER",
						id: "42",
						title: "Sam Park",
					}),
					places: [
						{
							placeKey: "nested",
							origin: "INHERITED",
							grantedBy: "parent",
							expiresAt: new Date(2027, 5, 30),
						},
					],
				},
			],
		};
		const data = directoryData({ tools: [], places: [child, group] }, [row]);
		expect(data.places[0]?.children[0]?.members[0]).toMatchObject({
			from: "parent",
			origin: "INHERITED",
			expiresAt: "30 June 2027",
		});
		const limited = directoryData(
			{ tools: [], places: [child, { ...group, membersVisible: false }] },
			[row],
		);
		expect(limited.places[0]).toMatchObject({ name: "parent", membersVisible: false, members: [] });
		expect(limited.places[0]?.children[0]?.members[0]).toMatchObject({
			origin: "INHERITED",
			from: undefined,
		});
	});
	it("does not display removed accounts, unknown place kinds, or a different tool’s membership", () => {
		const removed = { ...account, reference: { ...account.reference, availability: "REMOVED" } };
		const data = directoryData(
			{
				tools: [],
				places: [
					{ ...place("alpha", "REPOSITORY"), membersVisible: false },
					place("unknown", "UNKNOWN"),
					{ ...place("mismatch", "TEAM"), tool: "GITLAB", kind: "GROUP" },
					{ ...place("hidden-kind", "TEAM"), kind: undefined, parentKey: undefined },
					place("beta", "GROUP", "GITLAB"),
					{ ...place("gamma", "TEAM"), membersVisible: false },
				],
			},
			[member, { key: "removed", name: "Sam Park", accounts: [removed] }],
		);
		expect(data.people.map((row) => row.id)).toStrictEqual(["member/1"]);
		expect(data.places.map((root) => root.key)).toStrictEqual(["alpha", "beta", "gamma"]);
		expect(data.places.flatMap((root) => root.members)).toStrictEqual([]);
		expect(data.people[0]?.accounts[0]?.places).toStrictEqual([]);
	});
});
