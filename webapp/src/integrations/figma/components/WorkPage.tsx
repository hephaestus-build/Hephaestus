import { cn } from "cn";
import type { FigJamDetail } from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { useNow } from "@/hooks/use-now";
import type { ItemParts } from "@/integrations/define-integration";
import { symbolFor } from "@/integrations/figma/artwork";
import { nativeState } from "@/integrations/figma/components/states";
import { DevStatus, FigmaPath, State } from "@/integrations/figma/examples/Design";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { asDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import { BoardFacts, WorkContent } from "./WorkContent";
import styles from "@/integrations/figma/foundations/tokens.module.css";

export interface WorkPageProps extends ItemParts {
	detail: FigJamDetail;
}

/**
 * A board as FigJam opens it: the file name with its place, then the canvas with each section.
 * The facts stand beside it from 1024 px on a page, and below it in a drawer.
 */
export function WorkPage({
	reference,
	level,
	density,
	asOf,
	review,
	links,
	history,
	open,
	partLink,
	detail,
}: WorkPageProps) {
	const now = useNow();
	const place = isAvailableReference(reference.place) ? reference.place : undefined;
	const path = firstNonBlank(place?.path, place?.title, place?.nativeLabel);
	const state = reference.state && nativeState(reference.kind, reference.state.code);
	const { submittedBy } = detail;
	const submitter = isAvailableReference(submittedBy)
		? firstNonBlank(submittedBy.title, submittedBy.nativeLabel)
		: undefined;
	const submitted = asDate(detail.submittedAt);
	const Heading = level === 2 ? "h1" : "h2";
	return (
		<article className="grid min-w-0 gap-6">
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
					{(submitter !== undefined || submitted) && (
						<span className={styles.inline}>
							{submitter === undefined ? (
								"Submitted"
							) : (
								<>
									Submitted by
									<PersonAvatar
										size="sm"
										person={{
											name: submittedBy?.title,
											login: submittedBy?.nativeLabel,
											avatarUrl: address(submittedBy?.avatarUrl)?.href,
										}}
									/>
									<bdi className="text-(--ink)">{submitter}</bdi>
								</>
							)}
							{submitted && <Timestamp at={submitted} now={now} />}
						</span>
					)}
					<span>
						As of <Timestamp at={asOf} now={now} />
					</span>
					{open}
				</div>
			</header>
			<div
				className={cn(
					"grid min-w-0 items-start gap-6",
					density === "page" && "lg:grid-cols-[minmax(0,1fr)_16rem]",
				)}
			>
				<div className="grid min-w-0 gap-6">
					{review}
					<WorkContent detail={detail} level={level} />
					{history}
				</div>
				<aside aria-label="Board details" className="grid min-w-0 gap-6">
					<BoardFacts detail={detail} partLink={partLink} header />
					{links}
				</aside>
			</div>
		</article>
	);
}
