import { describe, expect, it } from "vitest";

import { listedVersionTitle, submittedVersionTitle } from "./SubmittedVersions";
import { threadTitle } from "./team-threads";

/** A title with a right-to-left override that, unisolated, would display the version number backwards. */
const SPOOF = "Journey map\u202E";

describe("titles that a member wrote", () => {
	it("keep a direction mark in a review's title away from its version number", () => {
		const title = threadTitle({
			reviewId: "r",
			versionNumber: 12,
			sealedAt: new Date(0),
			contentState: "SHOWN",
			itemTitle: SPOOF,
		});

		expect(title).toBe("\u2068Journey map\u202E\u2069, version 12");
	});

	it("keep a direction mark in a version's title away from its number and time", () => {
		const version = { available: true, title: SPOOF, number: 3, submittedAt: new Date(0) };

		expect(submittedVersionTitle(version)).toBe("\u2068Journey map\u202E\u2069, version 3");
		expect(listedVersionTitle(version)).toMatch(
			/^\u2068Journey map\u202E\u2069, version 3, submitted /u,
		);
	});

	it("isolate nothing that no member wrote", () => {
		expect(submittedVersionTitle({ available: true, number: 1 })).toBe("Submitted work, version 1");
		expect(submittedVersionTitle({ available: false, title: SPOOF, number: 1 })).toBe("Version 1");
		expect(
			threadTitle({
				reviewId: "r",
				versionNumber: 2,
				sealedAt: new Date(0),
				contentState: "UNAVAILABLE",
			}),
		).toBe("Version 2");
	});
});
