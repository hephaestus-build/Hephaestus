const NUMBER_FORMAT = new Intl.NumberFormat("en-US");
const COMPACT_FORMAT = new Intl.NumberFormat("en-US", {
	notation: "compact",
	maximumSignificantDigits: 3,
});

/** Product counts use the same English number grammar on every browser. */
export function formatNumber(value: number): string {
	return NUMBER_FORMAT.format(value);
}

/** Keep an unrecorded count distinct from a measured zero. */
export function formatOptionalNumber(value: number | null | undefined): string {
	return value == null ? "—" : formatNumber(value);
}

/** A count for a slot that holds at most five digits: {@link formatNumber} up to 99,999, then "1.23M". */
export function formatCompactNumber(value: number): string {
	return value > 99_999 ? COMPACT_FORMAT.format(value) : formatNumber(value);
}

export function shareOf(count: number, whole: number): number {
	return whole > 0 ? count / whole : 0;
}

/** "5%", "0.4%": whole from one up, one decimal below, so a small loss never reads as none. */
export function percentText(share: number): string {
	const percent = share * 100;
	if (percent === 0) {
		return "0%";
	}
	return percent >= 1
		? `${Math.round(percent)}%`
		: `${Math.max(0.1, Math.round(percent * 10) / 10)}%`;
}
