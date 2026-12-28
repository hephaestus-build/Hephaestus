import { expect, it } from "vitest";

import { nearDateText } from "./own-plan";

it("uses the reader's calendar to name steps up to seven days ahead", () => {
	const today = new Date(2026, 9, 23, 23, 30);

	expect(nearDateText("2026-10-23", today)).toBe("Friday");
	expect(nearDateText("2026-10-30", today)).toBe("Friday");
	expect(nearDateText("2026-10-31", today)).toBe("31 October 2026");
	expect(nearDateText("2026-10-22", today)).toBe("22 October 2026");
});
