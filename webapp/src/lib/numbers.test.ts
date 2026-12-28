import { expect, it } from "vitest";

import { formatCompactNumber, formatNumber, formatOptionalNumber } from "./numbers";

it("groups English counts with commas", () => {
	expect(formatNumber(1_234_567)).toBe("1,234,567");
});

it("distinguishes missing measurements from zero", () => {
	expect(formatOptionalNumber(undefined)).toBe("—");
	expect(formatOptionalNumber(null)).toBe("—");
	expect(formatOptionalNumber(0)).toBe("0");
	expect(formatOptionalNumber(10_000)).toBe("10,000");
});

it("keeps a compact count exact up to five digits and abbreviates it beyond", () => {
	expect(formatCompactNumber(0)).toBe("0");
	expect(formatCompactNumber(99_999)).toBe("99,999");
	expect(formatCompactNumber(100_000)).toBe("100K");
	expect(formatCompactNumber(1_234_567)).toBe("1.23M");
});
