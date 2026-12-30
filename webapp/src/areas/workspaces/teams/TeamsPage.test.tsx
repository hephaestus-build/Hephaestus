import { render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { exampleReference, exampleTeam } from "@/stories/integrations/test-data";

import type { TeamInfo } from "@/api/types.gen";

import { TeamsPage } from "./TeamsPage";

const team: TeamInfo = exampleTeam({
	id: 7,
	reference: exampleReference({
		provider: "GITHUB",
		kind: "team",
		id: "7",
		title: "Platform",
		url: "https://github.com/orgs/example/teams/platform",
	}),
	organization: "example",
	privacy: "VISIBLE",
	membershipCount: 0,
	repoPermissionCount: 0,
	slug: "platform",
	parentId: undefined,
	repositories: [],
	labels: [],
	members: [],
	hidden: false,
});

function prefersReducedMotion(matches: boolean) {
	const mediaQuery = window.matchMedia("(prefers-reduced-motion: reduce)");
	vi.spyOn(window, "matchMedia").mockReturnValue(Object.assign(mediaQuery, { matches }));
}

describe("TeamsPage link to a team", () => {
	let scrolls: (ScrollIntoViewOptions | boolean | undefined)[];

	beforeEach(() => {
		scrolls = [];
		// jsdom has no layout, so it has no scrollIntoView to spy on.
		Element.prototype.scrollIntoView = function (options) {
			scrolls.push(options);
		};
		window.location.hash = `#team-${team.id}`;
	});

	afterEach(() => {
		window.location.hash = "";
		Reflect.deleteProperty(Element.prototype, "scrollIntoView");
		vi.restoreAllMocks();
	});

	it("glides to the team when motion is welcome", () => {
		prefersReducedMotion(false);
		render(<TeamsPage teams={[team]} state={{ status: "ready" }} />);
		expect(scrolls).toStrictEqual([{ behavior: "smooth", block: "center" }]);
	});

	it("jumps to the team under reduced motion", () => {
		prefersReducedMotion(true);
		render(<TeamsPage teams={[team]} state={{ status: "ready" }} />);
		expect(scrolls).toStrictEqual([{ behavior: "auto", block: "center" }]);
	});
});
