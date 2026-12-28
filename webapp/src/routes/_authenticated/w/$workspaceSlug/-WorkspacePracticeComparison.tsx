import { getRouteApi } from "@tanstack/react-router";
import { entryLabel } from "@/lib/navigation-labels";

import type {
	PracticesAcrossWorkspace,
	PracticesAcrossWorkspaceTiles,
	WorkspaceGroupSplit,
} from "@/api/types.gen";
import { ALL_GROUPS_FOCUS, isFocusSwitchStep } from "@/areas/reviews/practice-focus/practice-focus";
import {
	FOCUS_FOOTER_COPY,
	focusSwitchName,
	PracticeFocusFooter,
} from "@/areas/reviews/practice-focus/PracticeFocusFooter";
import { usePracticeFocusSwitch } from "@/areas/reviews/practice-focus/use-practice-focus-switch";
import { PracticesAcrossTheWorkspacePage } from "@/areas/reviews/practices-across-the-workspace/PracticesAcrossTheWorkspacePage";
import {
	WorkspaceGroupLevel,
	type WorkspaceGroupLevelState,
} from "@/areas/reviews/practices-across-the-workspace/WorkspaceGroupLevel";
import { parseDetailStack } from "@/components/patterns/details/drawer/detail-stack";
import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { levelPathAt } from "@/components/patterns/details/drawer/level-path";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { type PanelState, panelState } from "@/lib/panel-state";

import type { PracticesSearch } from "./-practices-search";
import { useWorkspacePracticeComparison } from "./-workspace-practices-reads";

/** The reader's own group and practice levels are on their own tab, which this level links to. */
const LEVEL_KINDS = ["practice-group"] as const;

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/practices");

export function WorkspacePracticeComparison() {
	const { workspaceSlug } = Route.useParams();
	const { window, detail, practice } = Route.useSearch();
	const { overview: query, figures: tilesQuery } = useWorkspacePracticeComparison(
		workspaceSlug,
		window,
	);
	const stack = parseDetailStack(detail, LEVEL_KINDS);
	// The marked practice belongs to the group level and leaves the address with it.
	const stackControls = useDetailStack({
		levelParams: ["practice"],
		replaceOnClose: isFocusSwitchStep,
	});
	// Typed by this page's search, so a misspelt key does not compile.
	const setView = (view: Partial<PracticesSearch>) => stackControls.setView(view);
	const openGroupSlug = stack[0]?.id;
	const focusSwitch = usePracticeFocusSwitch(workspaceSlug);

	const state: PanelState<{ overview: PracticesAcrossWorkspace }> = panelState(
		query,
		(overview) => ({ status: "ready" as const, overview }),
	);
	const tiles: PanelState<{ tiles: PracticesAcrossWorkspaceTiles; stale: boolean }> = panelState(
		tilesQuery,
		(data) => ({
			status: "ready" as const,
			tiles: data,
			stale: tilesQuery.isPlaceholderData,
		}),
	);
	const overview = state.status === "ready" ? state.overview : undefined;
	// Each level reads its own group: a hand-edited address can stack two.
	const groupOf = (slug: string) => overview?.groups.find((each) => each.groupSlug === slug);
	const pathAt = levelPathAt(stack, {
		pageLabel: entryLabel("practices-across-the-workspace"),
		labelOf: (entry) => groupOf(entry.id)?.groupName ?? "Group",
	});

	return (
		<>
			<PracticesAcrossTheWorkspacePage
				embedded
				state={state}
				tiles={tiles}
				window={window}
				onWindowChange={(next) => setView({ window: next })}
				openGroupSlug={openGroupSlug}
				onOpenGroup={(groupSlug) => stackControls.open({ kind: "practice-group", id: groupSlug })}
				focusFooter={
					<PracticeFocusFooter
						{...FOCUS_FOOTER_COPY.workspaceAllGroups}
						placement="page"
						accessibleLabel={FOCUS_FOOTER_COPY.workspaceAllGroups.label}
						onSwitch={() => focusSwitch.toProfile(ALL_GROUPS_FOCUS)}
					/>
				}
			/>
			{/* Only the overview feeds the level, so a failed tiles read leaves it open. */}
			<DetailDrawerStack
				stack={stack}
				onClose={stackControls.close}
				footer={(entry) => (
					<PracticeFocusFooter
						{...FOCUS_FOOTER_COPY.workspaceGroup}
						accessibleLabel={focusSwitchName(
							FOCUS_FOOTER_COPY.workspaceGroup.label,
							groupOf(entry.id)?.groupName,
						)}
						onSwitch={() => focusSwitch.toProfile({ groupSlug: entry.id })}
					/>
				)}
			>
				{(entry, level) => (
					<WorkspaceGroupLevel
						nested={level.nested}
						path={pathAt(level)}
						state={levelState(state, groupOf(entry.id))}
						focusPracticeSlug={practice}
						onGoToPractice={(practiceSlug) =>
							focusSwitch.toProfile({ groupSlug: entry.id, practiceSlug })
						}
					/>
				)}
			</DetailDrawerStack>
		</>
	);
}

function levelState(
	state: PanelState<{ overview: PracticesAcrossWorkspace }>,
	group: WorkspaceGroupSplit | undefined,
): WorkspaceGroupLevelState {
	if (state.status !== "ready") {
		return state;
	}
	return group === undefined ? { status: "missing" } : { status: "ready", group };
}
