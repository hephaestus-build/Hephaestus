import { cn } from "cn";
import type { FigJamBoard } from "@/api/types.gen";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { describeRef, emptyScope } from "@/domain/items/ladder";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { symbolFor } from "@/integrations/figma/artwork";
import { nativeState } from "@/integrations/figma/components/states";
import { DevStatus, FigmaPath, State } from "@/integrations/figma/examples/Design";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { useNow } from "@/lib/hooks/use-now";
import { firstNonBlank } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import { BoardFacts, WorkContent } from "./WorkContent";
import layout from "@/domain/items/item-page.module.css";
import styles from "@/integrations/figma/foundations/tokens.module.css";

export interface WorkPageProps extends ItemParts {
	board: FigJamBoard;
}

/** The submitted FigJam board groups notes by section and keeps notes outside sections separate. */
export function WorkPage({
	reference,
	level,
	review,
	links,
	open,
	partLink,
	board,
}: WorkPageProps) {
	const now = useNow();
	const place = isAvailableReference(reference.place) ? reference.place : undefined;
	const path = firstNonBlank(place?.path, place?.title, place?.nativeLabel);
	const state = reference.state && nativeState(reference.kind, reference.state.code);
	const Heading = level === 2 ? "h1" : "h2";
	return (
		<article className={cn(layout.page, "grid min-w-0 gap-6")}>
			<header className={cn(styles.root, "grid min-w-0 gap-2")}>
				{place && path !== undefined && (
					<FigmaPath
						register="compact"
						parts={[{ icon: symbolFor(place.kind) ?? "folder", name: path }]}
					/>
				)}
				<div className="flex min-w-0 items-start gap-2">
					<SymbolIcon name={symbolFor(reference.kind) ?? "jam"} size={level === 2 ? 28 : 24} />
					<Heading
						className={cn(
							"font-semibold text-balance wrap-anywhere",
							level === 2 ? "text-2xl" : "text-xl",
						)}
						dir="auto"
					>
						{describeRef(reference, "named", emptyScope).label}
					</Heading>
				</div>
				<div
					className={cn(
						styles.muted,
						"flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1 text-sm",
					)}
				>
					{state?.handoff && <DevStatus handoff={state.handoff} />}
					{state && !state.handoff && <State value={state} />}
					{!state && reference.state && <bdi>{reference.state.name}</bdi>}
					<span className={styles.inline}>
						You submitted this board <Timestamp at={board.submittedAt} now={now} />
					</span>
					{open}
				</div>
			</header>
			<div className={layout.columns}>
				<div className={layout.review}>{review}</div>
				<div className={cn(layout.content, "min-w-0")}>
					<WorkContent board={board} level={level} />
				</div>
				<aside aria-label="Board details" className="grid min-w-0 gap-6">
					<BoardFacts board={board} partLink={partLink} />
					{links}
				</aside>
			</div>
		</article>
	);
}
