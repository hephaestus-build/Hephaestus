import { matchRanges, type MatchRange } from "@ui-sdk/core/text-match";

import {
	SETTINGS_GROUPS,
	SETTINGS_LABELS,
	type SettingId,
	type SettingsSectionId,
	type SettingWords,
} from "@/domain/navigation/settings-pages";

export interface SearchableSetting extends SettingWords {
	id: SettingId;
	section: SettingsSectionId;
}

export interface SettingsResult {
	/** Identifies the result among all of them. */
	value: string;
	section: SettingsSectionId;
	/** Absent for a section itself. */
	setting?: SettingId;
	label: string;
	/** The section that the setting is in. */
	detail?: string;
	/** The usual word for the setting that matched, when its name did not. */
	keyword?: string;
}

/**
 * What the words match, best first: a name that starts with them, a word in a name that does, a name
 * that has them elsewhere, and last the usual words for a setting. The name of a section finds the
 * section and not everything in it.
 */
export function findSettings(
	query: string,
	available: readonly SearchableSetting[],
): SettingsResult[] {
	const text = query.trim();
	if (text === "") {
		return [];
	}
	const found: { rank: number; result: SettingsResult }[] = [];
	for (const section of SETTINGS_GROUPS.flat()) {
		const label = SETTINGS_LABELS[section];
		const rank = rankOf(label, text);
		if (rank !== undefined) {
			found.push({ rank, result: { value: section, section, label } });
		}
		for (const setting of available) {
			if (setting.section !== section) {
				continue;
			}
			const { id, label: name, keywords } = setting;
			const nameRank = rankOf(name, text);
			const keyword =
				nameRank === undefined
					? keywords.find((word) => rankOf(word, text) !== undefined)
					: undefined;
			if (nameRank !== undefined || keyword !== undefined) {
				found.push({
					rank: nameRank ?? 3,
					result: {
						value: `${section}/${id}`,
						section,
						setting: id,
						label: name,
						detail: label,
						keyword,
					},
				});
			}
		}
	}
	return found.sort((a, b) => a.rank - b.rank).map(({ result }) => result);
}

function rankOf(name: string, text: string): number | undefined {
	const match = findMatch(name, text);
	if (match === undefined) {
		return undefined;
	}
	if (match.start === 0) {
		return 0;
	}
	return startsWord(name, match.start) ? 1 : 2;
}

/**
 * Where the words match in a name: at the start of a word if they can, or else inside one. One letter
 * inside a word is in almost every name, so it matches nothing.
 */
export function findMatch(name: string, query: string): MatchRange | undefined {
	const text = query.trim();
	for (const { index } of name.matchAll(/[\p{L}\p{N}]+/gu)) {
		const [match] = matchRanges(name.slice(index), text, "startsWith");
		if (match !== undefined) {
			return { start: index + match.start, end: index + match.end };
		}
	}
	return text.length > 1 ? matchRanges(name, text, "contains")[0] : undefined;
}

function startsWord(name: string, index: number) {
	return !/[\p{L}\p{N}]/u.test(name.charAt(index - 1));
}
