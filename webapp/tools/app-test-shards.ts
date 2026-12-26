/**
 * The app test files that take 15 seconds or more, with their seconds in CI: the mean of 11 merge groups
 * on 2026-12-26. An old or missing entry never leaves out a test. It only makes the shards less even.
 */
const SECONDS: ReadonlyMap<string, number> = new Map([
	["src/routes/_authenticated/w/$workspaceSlug/admin/-confirm-sweep-route.test.tsx", 109],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/-confirm-sweep-route.test.tsx", 108],
	[
		"src/routes/_authenticated/w/$workspaceSlug/admin/practices/-confirm-sweep-review-route.test.tsx",
		93,
	],
	["src/routes/_authenticated/w/$workspaceSlug/-activity-route.test.tsx", 83],
	["src/routes/_authenticated/w/$workspaceSlug/-confirm-sweep-route.test.tsx", 83],
	["src/routes/_authenticated/w/$workspaceSlug/-conversation-route.test.tsx", 52],
	["src/routes/_authenticated/-confirm-sweep-account-route.test.tsx", 51],
	["src/routes/_authenticated/-confirm-sweep-instance-route.test.tsx", 47],
	["src/routes/_authenticated/w/$workspaceSlug/-practice-profile-route.test.tsx", 44],
	["src/routes/_authenticated/w/$workspaceSlug/admin/-models-route.test.tsx", 41],
	["src/routes/_authenticated/w/$workspaceSlug/admin/-settings-route.test.tsx", 40],
	["src/routes/-command-palette-scope-route.test.tsx", 37],
	[
		"src/routes/_authenticated/w/$workspaceSlug/admin/integrations/-credential-recovery-route.test.tsx",
		36,
	],
	["src/routes/_authenticated/-admin-catalog-route.test.tsx", 33],
	[
		"src/routes/_authenticated/w/$workspaceSlug/team-projects/$teamProjectId/reviews/-project-review-route.test.tsx",
		32,
	],
	["src/routes/_authenticated/w/$workspaceSlug/admin/-members-route.test.tsx", 31],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/-review-route.test.tsx", 31],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-drawer-route.test.tsx", 31],
	["src/routes/_authenticated/-admin-models-route.test.tsx", 30],
	["src/routes/_authenticated/-admin-settings-route.test.tsx", 30],
	["src/routes/-workspace-root-route.test.tsx", 29],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-lists-route.test.tsx", 29],
	[
		"src/routes/_authenticated/w/$workspaceSlug/admin/mentoring-plans/-mentoring-plans-route.test.tsx",
		28,
	],
	["src/routes/-page-back-route.test.tsx", 27],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-layers-route.test.tsx", 27],
	["src/routes/_authenticated/workspaces/new/-gitlab-route.test.tsx", 27],
	["src/routes/_authenticated/-confirm-sweep-openable-route.test.tsx", 26],
	["src/routes/_authenticated/w/$workspaceSlug/admin/-team-projects-route.test.tsx", 26],
	["src/routes/-conversation-panel-availability-route.test.tsx", 23],
	["src/routes/-command-palette-route.test.tsx", 22],
	["src/routes/_authenticated/-pair-route.test.tsx", 22],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/-adoption-route.test.tsx", 21],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/-catalog-route.test.tsx", 20],
	["src/areas/reviews/admin/practice-reviews/trace-links.test.tsx", 19],
	["src/areas/practices/admin/practice-editor/PracticeDefinitionForm.test.tsx", 18],
	["src/routes/_authenticated/-admin-research-route.test.tsx", 18],
	["src/routes/_authenticated/-settings-slack-preferences-route.test.tsx", 18],
	[
		"src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-feedback-level-route.test.tsx",
		17,
	],
	[
		"src/routes/_authenticated/w/$workspaceSlug/admin/practices/-practice-proposals-route.test.tsx",
		16,
	],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-report-route.test.tsx", 15],
	["src/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-route.test.ts", 15],
]);

/** The mean seconds of every other file. */
const OTHER_SECONDS = 3.5;

export const seconds = (file: string): number => SECONDS.get(file) ?? OTHER_SECONDS;

/** Puts each file on one shard: the longest file first, on the shard with the least seconds so far. */
export function shards(files: readonly string[], count: number): string[][] {
	const parts = Array.from({ length: count }, () => ({ total: 0, files: [] as string[] }));
	const longestFirst = files.toSorted((a, b) => seconds(b) - seconds(a) || (a < b ? -1 : 1));
	for (const file of longestFirst) {
		const [part] = parts.toSorted((a, b) => a.total - b.total);
		if (part === undefined) {
			throw new Error("The tests need at least one shard");
		}
		part.total += seconds(file);
		part.files.push(file);
	}
	return parts.map((part) => part.files);
}
