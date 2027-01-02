import { ChevronDown, ChevronLeft, ChevronUp, XIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useState } from "react";

import { cn } from "cn";
import { Button } from "@/components/ui/button";
import {
	Drawer,
	DrawerClose,
	DrawerContent,
	DrawerDescription,
	DrawerHeader,
	DrawerTitle,
} from "@/components/ui/drawer";
import { ScrollArea } from "@/components/ui/scroll-area";
import { Skeleton } from "@/components/ui/skeleton";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { rendersContent } from "@/lib/react-node";

import { type DetailStackEntry, detailStackKey } from "./detail-stack";
import type { DetailDrawerHeaderProps } from "./DetailDrawerHeader";
import type { DetailDrawerStackProps } from "./DetailDrawerStack";
import { DetailPath } from "./DetailPath";
import { LevelFacts } from "./LevelFacts";
import type { LevelHeaderProps } from "./LevelHeader";
import { LevelTrail } from "./LevelTrail";
import { useArrived } from "./use-arrived";

// The code that a page loads with its first level (`level-parts.ts`): the drawers of the stack, the
// path row and the header of a level, and the drawer of a page. Import from here only through
// `useLevelParts`: a static import puts this code back in every page that opens a level.
export { DetailPanel } from "@/components/patterns/details/DetailPanel";

export interface DetailDrawerStackViewProps<TKind extends string> extends Omit<
	DetailDrawerStackProps<TKind>,
	"removedFocusId"
> {
	/** Where focus goes when the stack closes: what opened it, or the heading that stands in for it. */
	finalFocus: () => HTMLElement | null;
}

/** The drawers of an open stack. `DetailDrawerStack` describes them. */
export function DetailDrawerStackView<TKind extends string>({
	stack,
	guardedKinds,
	onClose,
	footer,
	children,
	finalFocus,
}: DetailDrawerStackViewProps<TKind>) {
	const [closing, setClosing] = useState<{ depth: number; key: string } | null>(null);

	// Cleared when the level that was closing leaves its depth, not on the completion frame — see
	// `DetailDrawerStack`. Held by identity, not depth alone: a level the caller swaps in at that depth
	// mid-close would otherwise mount shut and never open, and its unmounted predecessor never finishes
	// the close.
	if (closing !== null && keyAt(stack, closing.depth) !== closing.key) {
		setClosing(null);
	}
	const closingDepth = closing?.depth ?? null;
	const setClosingDepth = (depth: number) => {
		const key = keyAt(stack, depth);
		setClosing(key === undefined ? null : { depth, key });
	};

	return (
		<DetailDrawerLevelView
			// The entry owns the complete level lifecycle, including initial focus and nested arrival.
			key={keyAt(stack, 0)}
			depth={0}
			finalFocus={finalFocus}
			parentEntered
			stack={stack}
			guardedKinds={guardedKinds}
			closingDepth={closingDepth}
			setClosingDepth={setClosingDepth}
			onClose={onClose}
			footer={footer}
		>
			{children}
		</DetailDrawerLevelView>
	);
}

interface DetailDrawerLevelViewProps<TKind extends string> extends Omit<
	DetailDrawerStackProps<TKind>,
	"removedFocusId"
> {
	depth: number;
	/** Where focus goes when the outermost level closes; a nested level returns it to its parent. */
	finalFocus?: () => HTMLElement | null;
	parentEntered: boolean;
	closingDepth: number | null;
	setClosingDepth: (depth: number) => void;
}

/** A component, not a loop, because it owns `useArrived` and each level mounts at a different time. */
function DetailDrawerLevelView<TKind extends string>({
	depth,
	finalFocus,
	parentEntered,
	stack,
	guardedKinds,
	closingDepth,
	setClosingDepth,
	onClose,
	footer,
	children,
}: DetailDrawerLevelViewProps<TKind>) {
	const entry = stack[depth];
	const { arrived, mounted } = useArrived();
	// URL state can mount every level together. The parent takes native initial focus before its
	// child opens, so the child has a return target even when no control opened it.
	const [entered, setEntered] = useState(false);
	if (!entry) {
		return null;
	}

	const child = stack[depth + 1];
	// A jump to a breadcrumb can cross a guarded editor even when the front panel is read-only.
	function closeTo(target: number, cancel?: () => void) {
		if (guardedKinds && stack.slice(target).some(({ kind }) => guardedKinds.includes(kind))) {
			// Keep the draft mounted until the router accepts the navigation.
			cancel?.();
			onClose(target);
		} else {
			setClosingDepth(target);
		}
	}
	return (
		<Drawer
			// UI SDK shuts a parent's children anyway; this keeps the React tree in step.
			open={arrived && parentEntered && (closingDepth === null || depth < closingDepth)}
			swipeDirection="right"
			onOpenChange={(next, details) => {
				if (next) {
					return;
				}
				// UI SDK keeps a level that the URL removed while open on its parent's list of nested
				// popups, and closing the parent asks that level to close too. Nothing is left to close.
				if (!mounted.current) {
					details.cancel();
					return;
				}
				// Every way out is the same way out: Escape, a press outside, a swipe and the panel's
				// own controls all just close it. What protects a draft is the prompt
				// `useUnsavedChanges` raises on the navigation, not a gesture this refuses.
				const target = details.reason === "outside-press" ? pressedDepth(details.event) : depth;
				closeTo(target, () => details.cancel());
			}}
			onOpenChangeComplete={(next) => {
				if (next) {
					setEntered(true);
					return;
				}
				if (mounted.current && closingDepth === depth) {
					onClose(depth);
				}
			}}
		>
			<DrawerContent
				size="detail"
				finalFocus={finalFocus}
				style={{ "--levels-above": stack.length - depth - 1 }}
				data-covered={
					child !== undefined && (closingDepth === null || depth + 1 < closingDepth)
						? ""
						: undefined
				}
				data-detail-depth={depth}
			>
				{children(entry, { depth, nested: depth > 0, closeTo })}
				{footer?.(entry)}
				{child && (
					<DetailDrawerLevelView
						key={detailStackKey(child)}
						depth={depth + 1}
						parentEntered={entered}
						stack={stack}
						guardedKinds={guardedKinds}
						closingDepth={closingDepth}
						setClosingDepth={setClosingDepth}
						onClose={onClose}
						footer={footer}
					>
						{children}
					</DetailDrawerLevelView>
				)}
			</DrawerContent>
		</Drawer>
	);
}

function keyAt(stack: DetailStackEntry[], depth: number): string | undefined {
	const entry = stack[depth];
	return entry === undefined ? undefined : detailStackKey(entry);
}

/**
 * The depth to close down to for a press outside the front panel: one above the deepest covered
 * level under the pointer, or the whole stack when nothing but the page is there.
 */
function pressedDepth(event: MouseEvent | undefined): number {
	if (!event) {
		return 0;
	}
	const depths = document
		.elementsFromPoint(event.clientX, event.clientY)
		.flatMap((element) =>
			element instanceof HTMLElement && element.dataset.detailDepth !== undefined
				? [Number(element.dataset.detailDepth)]
				: [],
		);
	return depths.length > 0 ? Math.max(...depths) + 1 : 0;
}

/** The path row of a level. `DetailDrawerHeader` describes it. */
export function DetailDrawerHeaderView({
	nested = false,
	path: { trail, ...path },
	current,
	step,
	actions,
	personal = false,
	className,
	children,
}: DetailDrawerHeaderProps) {
	const hasActions = rendersContent(actions);
	// One control in the row has the shape of Back. With a way back, that is the way back.
	const closesToLevel = nested && trail === undefined;
	return (
		<DrawerHeader className={cn("gap-2", className)}>
			<div className="flex items-center gap-2">
				<DrawerClose
					data-tour-slot="level-close"
					render={<Button variant="ghost" size="icon-sm" />}
				>
					{closesToLevel ? <ChevronLeft className="rtl:rotate-180" /> : <XIcon />}
					<span className="sr-only">{closesToLevel ? "Back" : "Close"}</span>
				</DrawerClose>
				{trail !== undefined && <LevelTrail {...trail} />}
				<DetailPath {...path} current={current} currentPersonal={personal} />
				{(step !== undefined || hasActions) && (
					<div className="flex shrink-0 items-center gap-2">
						{step !== undefined && (
							<div className="flex items-center">
								<StepButton label={`Previous ${step.noun}`} link={step.previous}>
									<ChevronUp />
								</StepButton>
								<StepButton label={`Next ${step.noun}`} link={step.next}>
									<ChevronDown />
								</StepButton>
							</div>
						)}
						{hasActions && <div className="flex items-center gap-1">{actions}</div>}
					</div>
				)}
			</div>
			{children}
		</DrawerHeader>
	);
}

/** At the first and the last row, the absent side keeps its place, so the other side does not move. */
function StepButton({
	label,
	link,
	children,
}: {
	label: string;
	link: ReactElement | undefined;
	children: ReactNode;
}) {
	if (link === undefined) {
		return (
			<Button variant="ghost" size="icon-sm" aria-label={label} disabled>
				{children}
			</Button>
		);
	}
	return (
		<Tooltip type="label">
			<TooltipTrigger render={<Button variant="ghost" size="icon-sm" render={link} />}>
				{children}
			</TooltipTrigger>
			<TooltipContent side="bottom">{label}</TooltipContent>
		</Tooltip>
	);
}

/** The header of a level. `LevelHeader` describes it. */
export function LevelHeaderView({
	nested,
	path,
	current,
	title = current,
	mark,
	chips,
	facts,
	description,
	info,
	aside,
	step,
	actions,
	personal = false,
	loading = false,
}: LevelHeaderProps) {
	const heading = (
		<>
			{/* Keep the accessible name while the skeleton replaces the title. */}
			<DrawerTitle
				data-agent-hidden={personal && !loading ? "" : undefined}
				title={!loading && typeof title === "string" ? title : undefined}
				size="lg"
				className={cn("line-clamp-3 min-w-0 self-center", loading && "sr-only")}
			>
				{loading ? `Loading ${current}…` : title}
			</DrawerTitle>
			{loading && <Skeleton aria-hidden className="h-7 w-full max-w-md" />}
			{info && !loading && info.tip}
		</>
	);
	const standing = rendersContent(chips);
	return (
		<DetailDrawerHeaderView
			nested={nested}
			path={path}
			current={current}
			step={step}
			actions={actions}
			personal={personal}
		>
			{/* The path row stays in view. A head that is too tall scrolls, so the body keeps its room. */}
			<ScrollArea viewportClassName="max-h-[40dvh]">
				<div className="flex min-w-0 flex-wrap items-start gap-3">
					<div className={cn("flex min-w-0 flex-1 flex-col gap-2", aside && "basis-64")}>
						{facts === undefined ? (
							<>
								<div className="flex min-w-0 items-start gap-2">
									{mark}
									{heading}
								</div>
								{/* `empty:hidden`: a badge that renders nothing for its value leaves no gap behind. */}
								{standing && (
									<div className="flex flex-wrap items-center gap-x-2 gap-y-1 empty:hidden">
										{chips}
									</div>
								)}
							</>
						) : (
							<div className="grid min-w-0 grid-cols-[auto_minmax(0,1fr)] items-center gap-x-3 gap-y-2 @xl:gap-y-0.5">
								{mark && <div className="flex self-start @xl:row-span-2">{mark}</div>}
								<div
									className={cn(
										"flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1",
										!mark && "col-span-2",
									)}
								>
									{heading}
									{standing && chips}
								</div>
								<div className={cn("col-span-2 min-w-0", mark && "@xl:col-span-1 @xl:col-start-2")}>
									{loading ? (
										<Skeleton aria-hidden className="h-5 w-full max-w-xs" />
									) : (
										<LevelFacts facts={facts} personal={personal} />
									)}
								</div>
							</div>
						)}
						{rendersContent(description) && (
							<DrawerDescription render={<div />}>
								<div className="flex flex-col gap-1">{description}</div>
							</DrawerDescription>
						)}
						{info && !rendersContent(description) && (
							<DrawerDescription render={<div />} className="sr-only">
								<p>{info.lead}</p>
								{info.content}
							</DrawerDescription>
						)}
					</div>
					{aside && <div className="w-full min-w-0 @lg/drawer-heading:w-auto">{aside}</div>}
				</div>
			</ScrollArea>
		</DetailDrawerHeaderView>
	);
}
