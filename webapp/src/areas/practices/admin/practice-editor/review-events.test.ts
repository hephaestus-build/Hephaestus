import { assert, describe, expect, it } from "vitest";

import {
	eventBands,
	eventDef,
	eventLabel,
	eventProvider,
	withdrawnEvents,
} from "@/areas/practices/admin/practice-editor/review-events";

import {
	mergeRequestOption,
	mockDefinitionOptions,
	mockDocumentItemType,
	mockIssueItemType,
	mockPullRequestItemType,
	mockPullRequestReviewItemType,
	mockThreadItemType,
} from "./fixtures";

describe("eventDef", () => {
	it("gives every event of an item kind its own glyph, so the strip reads in greyscale", () => {
		for (const itemType of mockDefinitionOptions.itemTypes) {
			const icons = itemType.events.map((option) => eventDef(option.name).icon);

			expect(new Set(icons).size, itemType.kind).toBe(icons.length);
		}
	});

	it("draws an event this build has never met rather than dropping it", () => {
		const def = eventDef("wiki.page.forked");

		expect(def.phase).toBe("during");
		expect(def.repeats).toBe(false);
	});
});

describe("eventProvider", () => {
	it("uses only the source that offers the event and keeps a shared event neutral", () => {
		const [opened] = mockPullRequestItemType.events;
		assert(opened);
		const peer = { ...mergeRequestOption, provider: "GITHUB" };
		expect(eventProvider(opened, [peer, mergeRequestOption])).toBeUndefined();
		expect(eventProvider(opened, [{ ...peer, events: [] }, mergeRequestOption])).toBe("GITLAB");
		expect(eventProvider({ ...opened, raisedBy: [] }, [mergeRequestOption])).toBeUndefined();
	});

	it("keeps an event’s declared tool in an instance catalog without workspace options", () => {
		const [settled] = mockThreadItemType.events;
		assert(settled);
		expect(eventProvider(settled, [])).toBe("SLACK");
	});
});

describe("eventBands", () => {
	it("reads a pull request as start, churn, and two ways to end", () => {
		const bands = eventBands(mockPullRequestItemType.events);

		expect(
			bands.map((band) => [band.phase, band.events.map((option) => option.name)]),
		).toStrictEqual([
			["start", ["opened"]],
			["during", ["ready_for_review", "new_version", "edited"]],
			["end", ["merged", "closed"]],
		]);
	});

	it("starts a pull request review on its own submission, not on its parent pull request", () => {
		const bands = eventBands(mockPullRequestReviewItemType.events);

		expect(bands.map((band) => band.events.map((option) => option.name))).toStrictEqual([
			["submitted"],
		]);
	});

	it("warns that an issue's middle event repeats, because choosing it is a decision about volume", () => {
		const bands = eventBands(mockIssueItemType.events);

		expect(
			bands.map((band) => [band.phase, band.events.map((option) => option.name)]),
		).toStrictEqual([
			["start", ["opened"]],
			["during", ["new_version"]],
			["end", ["closed"]],
		]);
		expect(eventDef("new_version").repeats).toBe(true);
	});

	it("gives a document its own three events under the same three bands", () => {
		const bands = eventBands(mockDocumentItemType.events);

		expect(bands.map((band) => band.events.map((option) => option.name))).toStrictEqual([
			["published"],
			["new_version"],
			["archived"],
		]);
	});

	it("drops the bands an item kind has nothing in, rather than rendering them empty", () => {
		const bands = eventBands(mockThreadItemType.events);

		expect(bands).toHaveLength(1);
		const [only] = bands;
		assert(only);
		expect(only.phase).toBe("end");
	});
});

describe("withdrawnEvents", () => {
	it("finds nothing while every chosen event is one the item kind offers", () => {
		expect(withdrawnEvents(mockPullRequestItemType, ["opened", "merged"])).toStrictEqual([]);
	});

	it("names an event nothing on the wire explains in words, never by its id", () => {
		const [withdrawn] = withdrawnEvents(mockDocumentItemType, ["forked"]);

		expect(withdrawn?.name).toBe("forked");
		expect(withdrawn?.label).toBe("An event this version no longer offers");
		expect(eventLabel("forked", mockDocumentItemType.events)).toBe(
			"An event this version no longer offers",
		);
	});
});
