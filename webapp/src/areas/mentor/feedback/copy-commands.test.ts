import { describe, expect, it } from "vitest";

import { type CopyCommandOutcome, outcomeText, pendingText } from "./copy-commands";

describe("what the card says of a command", () => {
	it.each<[CopyCommandOutcome, string]>([
		[
			{ kind: "rejected", code: "card-command.rejected.stale-revision" },
			"The copy changed while you looked at it. Check it again, then confirm.",
		],
		[
			{ kind: "rejected", code: "card-command.rejected.not-allowed-now" },
			"This is not possible now. The card shows what you can do.",
		],
		[
			{ kind: "rejected", code: "card-command.rejected.not-yet-available" },
			"This is not available yet.",
		],
		[
			{ kind: "rejected", code: "card-command.rejected.exclusion-forbidden" },
			"Your workspace keeps this problem in the copy.",
		],
		[
			{ kind: "rejected", code: "card-command.rejected.open-proposal" },
			"Hephaestus is already writing a new copy.",
		],
		[
			{ kind: "rejected", code: "card-command.person-erased" },
			"Your data was erased, so the copy cannot change.",
		],
		[
			{ kind: "rejected", code: "card-command.rejected.operation-id-reused" },
			"This confirmation was already used for another change. Choose the command again.",
		],
		[
			{ kind: "rejected", code: "card-command.rejected.something-new" },
			"We could not confirm this. Try again.",
		],
		[{ kind: "refused", reason: "attempt-limit" }, "Hephaestus stopped after too many attempts."],
		[
			{ kind: "refused", reason: "edit-refused" },
			"The work's host refused the edit twice. The posted copy stays as it was.",
		],
		[{ kind: "refused", reason: "deadline" }, "Could not post in time."],
		[
			{ kind: "refused", reason: "publish-refused" },
			"The new copy did not pass its checks twice, so it was not posted.",
		],
		[
			{ kind: "refused", reason: "work-moved-on" },
			"The work was merged, closed or updated first, so nothing was posted.",
		],
		[
			{ kind: "refused", reason: "restored" },
			"The withdrawal was undone, so the copy stays on the work.",
		],
		[{ kind: "refused", reason: "something-new" }, "This did not work."],
	])("says what came back: %o", (outcome, says) => {
		expect(outcomeText(outcome)).toBe(says);
	});

	it("names a running command only when it knows it, and speaks of the copy, not of words, on a card that shows only its copy", () => {
		expect(pendingText("SOMETHING_NEW", false)).toBe("A change to the copy is running…");
		expect(pendingText("POST_EXACT", true)).toBe("Putting the copy back on the work…");
		expect(pendingText("POST_EXACT", false)).toBe("Posting these words…");
	});
});
