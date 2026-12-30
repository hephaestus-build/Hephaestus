import { cn } from "cn";
import { LockKeyholeIcon } from "lucide-react";
import { createContext, use, type DragEvent, type ReactNode } from "react";
import { WorkLink, WorkWorkspace } from "@/components/patterns/details/WorkLink";

import { TipPopover } from "@/components/patterns/content/TipPopover";
import { Avatar, AvatarFallback, AvatarImage, PersonAvatar } from "@/components/ui/avatar";
import { CopyButton } from "@/components/ui/copy-button";
import { FOCUS_RING } from "@/components/ui/focus";
import { HoverCard, HoverCardContent, HoverCardTrigger } from "@/components/ui/hover-card";
import { InlineLink } from "@/components/ui/inline-link";
import { PopoverTitle } from "@/components/ui/popover";
import { useMediaQuery } from "@/hooks/use-media-query";
import { getInitials } from "@/lib/avatar";
import { address } from "@/lib/external-address";
import {
	isAvailableReference,
	isVisibleReference,
	type ProviderReference,
} from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { andList, capitalise, hasText } from "@/lib/text";
import { useTextLevel } from "@/lib/text-level";
import { Citation, ItemPreview } from "./ItemPreview";
import { usePresentation } from "./presentation";

import {
	describeRef,
	emptyScope,
	isNumbered,
	loadingText,
	nativeText,
	referenceScope,
	refKey,
	refProps,
	richDetails,
	unavailableText,
	type Description,
	type Detail,
	type RefProps,
	type VisibleRef,
} from "./ladder";
import { groupCount, groupCounts, groupList, groupText, type RefGroupProps } from "./phrasing";

export {
	refLevels,
	refProps,
	isNumbered,
	supportsLevel,
	type RefLevel,
	type RefFacts,
	type RefTarget,
	type RefProps,
	type NumberedRef,
} from "./ladder";
export type { RefGroupProps } from "./phrasing";

const ScopeContext = createContext(emptyScope);

export function useRefScope() {
	return use(ScopeContext);
}

/** Supply all rows in the workspace view, even those off screen. Groups and sentences do this themselves. */
export function ItemScope({
	items,
	children,
}: {
	items: readonly ProviderReference[];
	children: ReactNode;
}) {
	const parent = useRefScope();
	const scope = referenceScope(parent.items.length > 0 ? [...parent.items, ...items] : items);
	return <ScopeContext value={scope}>{children}</ScopeContext>;
}

function Face({ to, compact }: { to: VisibleRef; compact: boolean }) {
	if (compact) {
		return (
			<Avatar className="size-4" aria-hidden>
				<AvatarImage src={address(to.avatarUrl)?.href} alt="" />
				<AvatarFallback className="text-2xs">
					{getInitials(to.title, to.nativeLabel).at(0)}
				</AvatarFallback>
			</Avatar>
		);
	}
	return (
		<PersonAvatar
			size="sm"
			person={{ name: to.title, login: to.nativeLabel, avatarUrl: address(to.avatarUrl)?.href }}
		/>
	);
}

function isPerson(to: VisibleRef) {
	return to.kind === "person" || to.kind === "account";
}

function SymbolFor({ to, standalone = false }: { to: VisibleRef; standalone?: boolean }) {
	const { icon: Icon, ink } = usePresentation(to);
	const person = isPerson(to);
	if (isAvailableReference(to) && (person || hasText(to.avatarUrl))) {
		// In a stack or mark, the button announces full names. Initials are decorative.
		return (
			<span className="inline-flex align-middle">
				<Avatar size="sm" aria-hidden>
					<AvatarImage src={address(to.avatarUrl)?.href} alt="" />
					{person || standalone ? (
						<AvatarFallback
							data-initials={getInitials(to.title, to.nativeLabel)}
							className="before:content-[attr(data-initials)]"
						/>
					) : (
						<AvatarFallback>
							<Icon size={16} aria-hidden />
						</AvatarFallback>
					)}
				</Avatar>
			</span>
		);
	}
	return (
		<Icon
			size={16}
			aria-hidden
			className={cn(
				"inline shrink-0 align-text-bottom",
				to.kind === "tool" ? "size-5" : "size-4",
				ink,
			)}
		/>
	);
}

function Details({
	description,
	details,
}: {
	description: Description;
	details: readonly Detail[];
}) {
	const { ink } = usePresentation(description.to);
	if (details.length === 0) {
		return null;
	}
	return (
		<span className="mt-1 flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-1 text-xs font-normal text-muted-foreground">
			{details.map(({ kind, text, to }, index) => (
				<span
					key={index}
					className={cn(
						"inline-flex max-w-full min-w-0 items-center gap-1",
						kind === "state" && ["font-medium", ink],
						kind === "label" &&
							"rounded-md bg-muted px-1.5 py-0.5 text-foreground forced-colors:border",
						kind === "person" && "text-foreground",
						kind === "time" && "@max-sm/ref:sr-only print:not-sr-only",
						kind === "label" && "@max-2xs/ref:sr-only print:not-sr-only",
					)}
				>
					<span className="sr-only"> · </span>
					{to && kind !== "label" && <SymbolFor to={to} />}
					<bdi className="min-w-0 wrap-anywhere">{text}</bdi>
				</span>
			))}
		</span>
	);
}

function Spelling({
	description,
	details,
	interactive,
	textOnly,
}: {
	description: Description;
	details: readonly Detail[];
	interactive: boolean;
	textOnly: boolean;
}) {
	const {
		mark,
		label,
		suffix,
		path,
		tool,
		server,
		needsOrigin,
		ordinal,
		note,
		visual,
		to,
		expanded,
	} = description;
	const Mark = visual.mark;
	const announceAfterSource = details.length > 0 || (expanded && interactive);
	const symbol = (
		<span
			role="img"
			aria-label={description.glyphLabel}
			aria-hidden={mark || announceAfterSource || isPerson(to) || undefined}
		>
			<SymbolFor to={to} standalone={mark} />
		</span>
	);
	if (mark) {
		return (
			<>
				<span className="print:hidden">{symbol}</span>
				<span className="sr-only print:not-sr-only">{description.accessible}</span>
			</>
		);
	}
	const title = (
		<>
			<bdi
				dir={isNumbered(to) && suffix === undefined ? "ltr" : "auto"}
				className="font-medium wrap-anywhere"
			>
				{label}
			</bdi>
			{hasText(suffix) && (
				<>
					{" "}
					<bdi
						dir={isNumbered(to) ? "ltr" : "auto"}
						className="font-normal wrap-anywhere text-muted-foreground tabular-nums"
					>
						{suffix}
					</bdi>
				</>
			)}
		</>
	);
	const firstSeparator = expanded ? <span className="sr-only"> · </span> : " · ";
	const location = (
		<span className="font-normal wrap-anywhere text-muted-foreground">
			{hasText(path) && (
				<>
					{firstSeparator}
					<bdi>{path}</bdi>
				</>
			)}
			{hasText(tool) && (
				<>
					{hasText(path) ? " · " : firstSeparator}
					{Mark && (
						<Mark
							aria-hidden
							size={14}
							className="me-1 inline size-3.5 align-text-bottom text-foreground forced-colors:hidden"
						/>
					)}
					<bdi>{tool}</bdi>
				</>
			)}
			{hasText(server) && (
				<span
					className={cn(expanded && !needsOrigin && "@max-[15rem]/ref:sr-only print:not-sr-only")}
				>
					{hasText(path) || hasText(tool) ? " · " : firstSeparator}
					<bdi dir="ltr">{server}</bdi>
				</span>
			)}
			{hasText(ordinal) && (
				<>
					{" "}
					· <bdi>{ordinal}</bdi>
				</>
			)}
			{hasText(note) && (
				<>
					{" "}
					· <bdi>{note}</bdi>
				</>
			)}
		</span>
	);
	if (!expanded) {
		return (
			<>
				<span
					className={cn(
						isNumbered(to) && suffix === undefined && "inline-block max-w-full align-bottom",
					)}
				>
					{!textOnly && <span className="me-1">{symbol}</span>}
					{title}
				</span>
				{location}
			</>
		);
	}
	return (
		<span className="@container/ref inline-flex w-full min-w-0 items-start gap-2 align-top">
			<span className="shrink-0">{symbol}</span>
			<span className="min-w-0 grow">
				<span className="block">{title}</span>
				<span className="block text-xs">{location}</span>
				{announceAfterSource && (
					<span className="sr-only">
						{" "}
						· {details.length > 0 ? capitalise(to.noun.one) : description.glyphLabel}
					</span>
				)}
				<Details description={description} details={details} />
			</span>
		</span>
	);
}

type Interaction = Pick<RefProps, "interactive" | "onOpen" | "facts"> & {
	description: Description;
};

function Preview({ description, facts, interactive, onOpen }: Interaction) {
	const { to, active, href } = description;
	const copy = nativeText(to);
	return (
		<div data-agent-hidden className="grid min-w-0 gap-2">
			<ItemPreview to={to} facts={facts} />
			{interactive === true && active && (
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs print:hidden">
					{onOpen && (
						<InlineLink tone="prose" onClick={() => onOpen(to)}>
							Open here
						</InlineLink>
					)}
					{hasText(href) && (
						<InlineLink tone="prose" href={href} external>
							Open in {to.origin.name}
						</InlineLink>
					)}
					<div className="ms-auto">
						<CopyButton value={copy} aria-label={`Copy ${copy}`} />
					</div>
				</div>
			)}
		</div>
	);
}

function PreviewTrigger({
	itemId: explicitId,
	description,
	facts,
	onOpen,
	quiet,
	children,
}: Interaction & { itemId?: string; quiet: boolean; children: ReactNode }) {
	const { to, accessible, href, mark, expanded } = description;
	const workspaceSlug = use(WorkWorkspace);
	const itemId = isAvailableReference(to) ? (explicitId ?? to.itemId) : undefined;
	const internal = workspaceSlug !== undefined && hasText(itemId);
	const touch = useMediaQuery("(hover: none), (pointer: coarse)");
	const preview = <Preview description={description} facts={facts} interactive onOpen={onOpen} />;
	const layout = cn(
		"max-w-full min-w-0 text-start wrap-anywhere select-text",
		expanded && "inline-flex w-full items-start align-top",
	);
	function drag(event: DragEvent<HTMLElement>) {
		event.dataTransfer.effectAllowed = "copy";
		event.dataTransfer.setData("text/plain", nativeText(to));
		if (hasText(href)) {
			event.dataTransfer.setData("text/uri-list", href);
		}
	}
	if ((internal || (hasText(href) && !touch && !mark)) && !onOpen) {
		const label = internal ? accessible : `${accessible} (opens in a new tab)`;
		return (
			<HoverCard>
				<HoverCardTrigger
					render={
						<InlineLink
							{...(internal
								? { render: <WorkLink workspaceSlug={workspaceSlug} itemId={itemId} /> }
								: { href, external: true, revealArrowOnIntent: true })}
							tone={expanded || quiet ? "default" : "prose"}
							className={layout}
							aria-label={expanded ? undefined : label}
							onDragStart={internal ? undefined : drag}
						/>
					}
				>
					{children}
				</HoverCardTrigger>
				<HoverCardContent
					data-agent-hidden
					className="max-h-(--available-height) w-80 overflow-y-auto overscroll-contain print:hidden"
				>
					{preview}
				</HoverCardContent>
			</HoverCard>
		);
	}
	return (
		<TipPopover
			trigger={
				<button
					type="button"
					className={cn(
						layout,
						FOCUS_RING,
						"cursor-pointer rounded-sm hover:text-highlight data-open:text-highlight",
						mark
							? "inline-flex size-6 items-center justify-center align-middle pointer-coarse:size-11"
							: [
									"decoration-dotted underline-offset-3",
									quiet ? "hover:underline focus-visible:underline" : "underline",
								],
					)}
					aria-label={expanded ? undefined : accessible}
					draggable
					onDragStart={internal ? undefined : drag}
				/>
			}
			content={
				<>
					<PopoverTitle data-agent-hidden className="sr-only">
						{accessible}
					</PopoverTitle>
					{preview}
				</>
			}
		>
			{children}
		</TipPopover>
	);
}

function visibleLocation(to: VisibleRef) {
	return to.place !== undefined && !isVisibleReference(to.place)
		? { ...to, path: undefined, place: { availability: "UNAVAILABLE" as const } }
		: to;
}

/** A reference in a sentence, cell or title. Choose a level only to override the surrounding text. */
export function ItemReference({
	itemId,
	to,
	level,
	facts,
	interactive = true,
	onOpen,
	quiet = false,
	textOnly = false,
}: RefProps & {
	itemId?: string;
	/** Use 16 px avatars in dense rows. Underline links on hover or keyboard focus. */
	quiet?: boolean;
	/** Show the place name or path alone when the heading already identifies the tool and host. */
	textOnly?: boolean;
}) {
	const text = useTextLevel();
	const scope = useRefScope();
	if (to === "loading") {
		return (
			<span
				aria-busy
				className="inline-block h-4 w-24 max-w-full animate-pulse rounded-md bg-muted align-middle motion-reduce:animate-none"
			>
				<span className="sr-only">{loadingText}</span>
			</span>
		);
	}
	if (!isVisibleReference(to)) {
		return (
			<span className="text-muted-foreground">
				<LockKeyholeIcon aria-hidden className="me-1 inline size-3.5 align-text-bottom" />
				{unavailableText}
			</span>
		);
	}
	const compact = text === "cell" && isNumbered(to) ? "number" : "short";
	const detail = level ?? (text === "title" ? "named" : compact);
	const visible = visibleLocation(to);
	const description = describeRef(visible, detail, scope);
	if (detail === "evidence") {
		return (
			<Citation to={visible} facts={hasText(facts?.evidence?.text.trim()) ? facts : undefined} />
		);
	}
	if (detail === "preview") {
		return (
			<Preview description={description} interactive={interactive} facts={facts} onOpen={onOpen} />
		);
	}
	const details = detail === "rich" ? richDetails(description, facts) : [];
	const omitSymbol = textOnly && detail === "named";
	// Keep decorative initials out of the visible link label for voice control.
	const linked = interactive && description.active;
	const beside =
		!omitSymbol &&
		!description.mark &&
		!description.expanded &&
		(linked || quiet) &&
		isPerson(visible) &&
		isAvailableReference(visible);
	const nameAlone =
		quiet &&
		detail === "named" &&
		isPerson(visible) &&
		!description.needsOrigin &&
		scope.byName.get(description.label)?.size === 1;
	let words = description;
	if (omitSymbol) {
		words = {
			...description,
			label: visible.path ?? description.label,
			suffix: hasText(visible.path) ? undefined : description.suffix,
			path: undefined,
			tool: undefined,
			server: undefined,
		};
	} else if (nameAlone) {
		words = { ...description, suffix: undefined };
	}
	const spelling = (
		<Spelling
			textOnly={omitSymbol || beside}
			description={words}
			details={details}
			interactive={interactive}
		/>
	);
	const accessible = [
		description.accessible,
		...details
			.filter(({ kind }) => kind !== "state" && kind !== "trait")
			.map(({ text: label }) => label),
	].join(" · ");
	const trigger = linked ? (
		<PreviewTrigger
			itemId={isAvailableReference(visible) ? (itemId ?? visible.itemId) : undefined}
			key={refKey(to)}
			quiet={quiet}
			description={{ ...description, accessible }}
			facts={facts}
			onOpen={onOpen}
		>
			{spelling}
		</PreviewTrigger>
	) : (
		<span
			className={description.expanded ? "inline-block w-full min-w-0 align-top" : "wrap-anywhere"}
		>
			{spelling}
		</span>
	);
	return beside ? (
		<span className="min-w-0 wrap-anywhere">
			<span className="me-1 inline-flex align-middle">
				<Face to={visible} compact={quiet} />
			</span>
			{trigger}
		</span>
	) : (
		trigger
	);
}

function GroupButton({
	items,
	title = groupCount(items),
	children,
	name,
}: {
	items: readonly ProviderReference[];
	children: ReactNode;
	name: string;
	title?: string;
}) {
	return (
		<TipPopover
			trigger={
				<button
					type="button"
					aria-label={name}
					className={cn(
						FOCUS_RING,
						"inline-flex max-w-full cursor-pointer items-center rounded-sm align-middle text-muted-foreground hover:text-highlight hover:underline",
					)}
				/>
			}
			content={
				<>
					<PopoverTitle>{title}</PopoverTitle>
					<ul className="grid gap-2">
						{items.map((to, index) => (
							<li className="min-w-0" key={index}>
								<ItemReference to={to} level="placed" />
							</li>
						))}
					</ul>
				</>
			}
		>
			{children}
		</TipPopover>
	);
}

function GroupContents(props: RefGroupProps) {
	const scope = useRefScope();
	const { variant, items, interactive = true } = props;
	if (variant === "count") {
		if (!interactive) {
			return groupCount(items);
		}
		const groups = groupCounts(items);
		return andList.formatToParts(groups.map((_, index) => String(index))).map(({ type, value }) => {
			if (type === "literal") {
				return value;
			}
			const group = groups[Number(value)];
			if (!group || group.key === "unavailable") {
				return group?.label;
			}
			return (
				<GroupButton key={group.key} items={group.pieces} name={group.label} title={group.label}>
					{group.label}
				</GroupButton>
			);
		});
	}
	const { shown, rest, parts } = groupList(props);
	if (variant === "stack") {
		const name = groupText(props, scope);
		if (!interactive) {
			return name;
		}
		return (
			<GroupButton
				items={items}
				name={rest.length > 0 ? `${name} +${formatNumber(rest.length)}` : name}
			>
				<span className="inline-flex max-w-full flex-wrap -space-x-1.5">
					{shown.map((to, index) => (
						<span key={index} className="rounded-full bg-background ring-2 ring-background">
							{isAvailableReference(to) ? (
								<SymbolFor to={to} />
							) : (
								<LockKeyholeIcon aria-hidden className="size-6" />
							)}
						</span>
					))}
				</span>
				{rest.length > 0 && (
					<span className="ms-1 text-xs tabular-nums">+{formatNumber(rest.length)}</span>
				)}
			</GroupButton>
		);
	}
	return parts.map((part, index) => {
		if (typeof part === "string") {
			return part;
		}
		if ("rest" in part) {
			return interactive ? (
				<GroupButton key="more" name={part.text} items={part.rest}>
					{part.text}
				</GroupButton>
			) : (
				part.text
			);
		}
		const token = refProps(part.to, props.level ?? "short");
		return token && <ItemReference key={index} {...token} interactive={interactive} />;
	});
}

/** The limit affects layout only. A hidden sibling still disambiguates a visible one. */
export function RefGroup(props: RefGroupProps) {
	if (props.items.length === 0) {
		return null;
	}
	return (
		<ItemScope items={props.items}>
			<GroupContents {...props} />
		</ItemScope>
	);
}
