import { describe, expect, it } from "vitest";

import { ada, PEOPLE, publicActivityOf } from "@/stories/activity-story-data";

import { publicPeopleRows } from "./activity-people-rows";

describe("publicPeopleRows", () => {
	const rows = publicPeopleRows(publicActivityOf(PEOPLE));

	it("keeps the public profile and its route login together", () => {
		const [first] = rows.people;
		expect(first?.person).toStrictEqual({
			id: "ada",
			login: "ada",
			reference: ada.reference,
		});
	});

	it("marks a first contribution by the same login", () => {
		expect(rows.highlights.firstContributors).toStrictEqual(["elodie"]);
	});
});
