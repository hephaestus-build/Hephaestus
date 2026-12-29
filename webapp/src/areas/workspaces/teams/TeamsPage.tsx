import { type ReactNode, useId, useLayoutEffect } from "react";

import type { TeamInfo } from "@/api/types.gen";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import type { PanelState } from "@/lib/panel-state";

import { visibleTeamTree } from "./visible-team-tree";

export interface TeamsPageProps {
	teams: TeamInfo[];
	/**
	 * The team list's read. A failed read is never shown as a workspace with no teams; a refresh that
	 * failed and may pass on retry keeps the teams it could not replace.
	 */
	state: PanelState<{ refresh?: { error: unknown; onRetry: () => void; pending: boolean } }>;
}

/**
 * Per team, every member that already appears somewhere below it. A team card subtracts this set so
 * a person is listed once — at the deepest team they belong to — rather than repeated up the chain.
 */
function collectDescendantMemberIds(
	visibleTeams: TeamInfo[],
	childrenMap: Map<number, TeamInfo[]>,
	membersByTeamId: Map<number, Set<number>>,
): Map<number, Set<number>> {
	const memo = new Map<number, Set<number>>();

	const collect = (teamId: number): Set<number> => {
		const cached = memo.get(teamId);
		if (cached !== undefined) {
			return cached;
		}
		const children = childrenMap.get(teamId) ?? [];
		const res = new Set<number>();
		for (const child of children) {
			for (const id of membersByTeamId.get(child.id) ?? []) {
				res.add(id);
			}
			for (const id of collect(child.id)) {
				res.add(id);
			}
		}
		memo.set(teamId, res);
		return res;
	};

	for (const team of visibleTeams) {
		collect(team.id);
	}
	return memo;
}

export function TeamsPage({ teams, state }: TeamsPageProps) {
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const visibleTeams = teams.filter((t) => !t.hidden);
	const { roots, childrenOf: childrenMap } = visibleTeamTree(teams);
	const membersByTeamId = new Map(
		visibleTeams.map((t) => [t.id, new Set(t.members.map((member) => member.id))]),
	);
	const descendantMemberIdsMap = collectDescendantMemberIds(
		visibleTeams,
		childrenMap,
		membersByTeamId,
	);

	const renderTeamNode = (team: TeamInfo, depth = 0) => {
		const children = childrenMap.get(team.id) ?? [];
		const descendants = descendantMemberIdsMap.get(team.id) ?? new Set<number>();
		const filteredContributors = team.members
			.filter((member) => !descendants.has(member.id))
			.sort((a, b) => refText(a.reference, "named").localeCompare(refText(b.reference, "named")));
		const maybeEmptyState =
			descendants.size === 0 ? (
				<p className="py-6 text-center text-sm text-muted-foreground">No members to show</p>
			) : undefined;
		const content = (
			<>
				{filteredContributors.length > 0 ? (
					<ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
						{filteredContributors.map((member) => (
							<li key={member.id} className="min-w-0">
								<ItemReference to={member.reference} level="placed" />
							</li>
						))}
					</ul>
				) : (
					maybeEmptyState
				)}
				{children.length > 0 && (
					<div className="space-y-5">
						{children.map((child) => renderTeamNode(child, depth + 1))}
					</div>
				)}
			</>
		);

		if (depth > 0) {
			return (
				<section
					key={team.id}
					id={`team-${team.id}`}
					className="min-w-0 space-y-4 border-l pl-3 sm:pl-4"
				>
					<h3 className="text-sm font-semibold">
						<ItemReference to={team.reference} level="named" />
					</h3>
					{content}
				</section>
			);
		}

		return (
			<Card key={team.id} id={`team-${team.id}`}>
				<CardHeader>
					<CardTitle>
						<h2>
							<ItemReference to={team.reference} level="named" />
						</h2>
					</CardTitle>
				</CardHeader>
				<CardContent className="min-w-0 space-y-5">{content}</CardContent>
			</Card>
		);
	};

	useLayoutEffect(() => {
		let observer: MutationObserver | null = null;

		const cleanupObserver = () => {
			observer?.disconnect();
			observer = null;
		};

		const scrollToHash = (): boolean => {
			const { hash } = window.location;
			if (!hash) {
				return false;
			}
			const id = hash.slice(1);
			// A long smooth scroll is the motion that reduced motion asks to drop; the jump keeps the meaning.
			const behavior = window.matchMedia("(prefers-reduced-motion: reduce)").matches
				? "auto"
				: "smooth";
			const el = document.getElementById(id);
			if (el) {
				el.scrollIntoView({ behavior, block: "center" });
				return true;
			}
			requestAnimationFrame(() => {
				const elNext = document.getElementById(id);
				if (elNext) {
					elNext.scrollIntoView({ behavior, block: "center" });
				}
			});
			return false;
		};

		const ensureScroll = () => {
			if (!window.location.hash) {
				cleanupObserver();
				return;
			}

			if (scrollToHash()) {
				cleanupObserver();
				return;
			}

			if (!observer) {
				observer = new MutationObserver(() => {
					if (scrollToHash()) {
						cleanupObserver();
					}
				});
				observer.observe(document.body, { childList: true, subtree: true });
			}
		};

		ensureScroll();
		window.addEventListener("hashchange", ensureScroll);
		return () => {
			cleanupObserver();
			window.removeEventListener("hashchange", ensureScroll);
		};
	}, []);

	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			<div className="space-y-4">
				{["a", "b", "c"].map((id) => (
					<Card key={id}>
						<CardHeader>
							<Skeleton className="h-6 w-1/4" />
						</CardHeader>
						<CardContent>
							<div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3" aria-busy>
								{["a", "b", "c"].map((key) => (
									<ItemReference key={key} to="loading" level="placed" />
								))}
							</div>
						</CardContent>
					</Card>
				))}
			</div>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load teams"
				onRetry={state.onRetry}
				pending={state.pending}
				retryRef={retryRef}
			/>
		);
	} else if (roots.length > 0) {
		body = (
			<ItemScope
				items={visibleTeams.flatMap((team) => [
					team.reference,
					...team.members.map((member) => member.reference),
				])}
			>
				<div className="space-y-4">{roots.map((team) => renderTeamNode(team))}</div>
			</ItemScope>
		);
	} else {
		body = (
			<p className="py-8 text-center text-muted-foreground">
				No teams yet. Teams appear here after they sync from your connected provider.
			</p>
		);
	}

	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS.teams}
				description="See members grouped by team and explore their activity."
				headingId={state.status === "ready" ? headingId : undefined}
			/>

			{state.status === "ready" && state.refresh !== undefined && (
				<QueryErrorAlert
					error={state.refresh.error}
					title="We could not refresh teams"
					onRetry={state.refresh.onRetry}
					pending={state.refresh.pending}
				/>
			)}
			{body}
		</PageLayout>
	);
}
