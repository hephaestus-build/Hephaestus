import { cn } from "cn";
import type { NativeProps } from "@/domain/integrations/contract/native";
import type { CitationViews } from "@/domain/integrations/contract/views";
import { ItemReference } from "@/domain/items/ItemReference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { symbolFor } from "@/integrations/figma/artwork";
import { nativeState } from "@/integrations/figma/components/states";
import { Timestamp } from "@/integrations/figma/components/Timestamp";
import { DevStatus, FigmaPath, State, type Surface } from "@/integrations/figma/examples/Design";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { asDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { FigJamBoard, type FigJamExcerpt, JamCanvas, JamSection, StickyNote } from "./FigJam";
import n from "./Preview.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

function Heading({ to, facts }: NativeProps) {
	const visiblePath =
		to.place === undefined || isAvailableReference(to.place) ? to.path : undefined;
	const name = firstNonBlank(to.title, to.nativeLabel, visiblePath, to.noun.one);
	const place = isAvailableReference(to.place) ? to.place : undefined;
	const path = firstNonBlank(place?.path, place?.title, place?.nativeLabel, visiblePath);
	const placeIcon = place && symbolFor(place.kind);
	const icon = symbolFor(to.kind);
	const state = to.state && nativeState(to.kind, to.state.code);
	return (
		<div className={cn(s.root, n.heading)}>
			{path !== undefined && path !== name && (
				<FigmaPath register="compact" parts={[{ icon: placeIcon ?? "link", name: path }]} />
			)}
			<div className={cn(s.inline, n.title)}>
				<SymbolIcon name={icon ?? "unknown"} size={icon === "design" || icon === "jam" ? 24 : 18} />
				<div className={s.stack}>
					<strong>
						<bdi>{name}</bdi>
					</strong>
					{to.nativeLabel !== undefined && to.nativeLabel !== name && (
						<bdi className={s.subtitle}>{to.nativeLabel}</bdi>
					)}
				</div>
			</div>
			{state?.handoff && <DevStatus handoff={state.handoff} />}
			{state && !state.handoff && <State value={state} />}
			{!state && to.state && (
				<span className={cn(s.muted, s.inline)}>
					<SymbolIcon name="unknown" />
					<bdi>{to.state.name}</bdi>
				</span>
			)}
			{to.traits?.map((trait) => (
				<bdi className={s.subtitle} key={trait.code}>
					{trait.name}
				</bdi>
			))}
			{facts?.people?.map(
				({ role, person }) =>
					isAvailableReference(person) && (
						<div
							className={cn(s.inline, s.muted, n.person)}
							key={`${person.origin.sourceKey}/${person.id}/${role.code}`}
						>
							<bdi>{role.name}</bdi>{" "}
							<ItemReference to={person} level="named" interactive={false} quiet />
						</div>
					),
			)}
		</div>
	);
}

/** The frame supplies the source, age, excerpt notice and link. */
export function NativePreview({ to, facts }: NativeProps) {
	if (!isAvailableReference(to)) {
		return null;
	}
	return (
		<div className={cn(s.root, n.preview)}>
			<Heading to={to} facts={facts} />
		</div>
	);
}

/** Keep the words intact even when the capture could not identify a connector end. */
export function BoardEntry({
	kind,
	text,
	register = "native",
}: Surface & { kind: string; text: string }) {
	const icon = symbolFor(kind);
	if (icon === "section") {
		return <JamSection name={text} register={register} />;
	}
	if (icon === "sticky") {
		return <StickyNote note={{ text }} register={register} />;
	}
	return (
		<div className={cn(s.root, s.inline, n.excerpt)} data-register={register} data-kind={icon}>
			{kind !== "figma.board" && (
				<SymbolIcon
					name={icon ?? "unknown"}
					size={icon === "connector" && register === "native" ? 24 : 16}
				/>
			)}
			<bdi>{text}</bdi>
		</div>
	);
}

export function BoardExcerpt({
	kind,
	text,
	location,
	board,
	register = "native",
}: Surface & { kind: string; text: string; location?: string; board?: FigJamExcerpt }) {
	const entry = <BoardEntry kind={kind} text={text} register={register} />;
	const plain = register === "native" ? <JamCanvas>{entry}</JamCanvas> : entry;
	return (
		<>
			{location !== undefined && location !== board?.section && (
				<FigmaPath parts={[{ icon: "link", name: location }]} register={register} />
			)}
			{board && board.notes.length > 0 ? <FigJamBoard board={board} register={register} /> : plain}
		</>
	);
}

/** One element of a board as the server reads it from a submission. */
export interface BoardElement {
	id: string;
	kind: string;
	label: string;
	parentId?: string;
	text: readonly string[];
}

export function CapturedElement({ element, register }: Surface & { element: BoardElement }) {
	return <BoardExcerpt kind={element.kind} text={element.text.join("\n")} register={register} />;
}

/** Direct children in capture order. The capture has no coordinates or connector endpoint IDs. */
export function CapturedSection({
	elements,
	sectionId,
	register = "native",
}: Surface & { elements: readonly BoardElement[]; sectionId: string }) {
	const section = elements.find(
		(element) => element.id === sectionId && symbolFor(element.kind) === "section",
	);
	if (!section) {
		return null;
	}
	const body = (
		<JamSection name={firstNonBlank(section.text.join("\n"), section.label)} register={register}>
			<div className={n.group} data-register={register}>
				{elements
					.filter((element) => element.parentId === sectionId)
					.map((element) => (
						<BoardEntry
							key={element.id}
							kind={element.kind}
							text={firstNonBlank(element.text.join("\n"), element.label) ?? ""}
							register={register}
						/>
					))}
			</div>
		</JamSection>
	);
	return register === "native" ? <JamCanvas>{body}</JamCanvas> : body;
}

export function NativeEvidence({ to, facts }: NativeProps) {
	if (!isAvailableReference(to)) {
		return null;
	}
	const evidence = facts?.evidence;
	if (
		evidence === undefined ||
		(!evidence.text.trim() &&
			(evidence.kind !== "board" || (evidence.board?.notes.length ?? 0) === 0))
	) {
		return null;
	}
	const author =
		evidence.kind === "comment"
			? facts?.people?.find(
					({ role, person }) => role.code === "COMMENT_AUTHOR" && isAvailableReference(person),
				)
			: undefined;
	const { replies } = evidence;
	const replyTime = asDate(replies?.at);
	return (
		<div className={cn(s.root, n.preview)}>
			<Heading
				to={to}
				facts={
					author ? { ...facts, people: facts?.people?.filter((entry) => entry !== author) } : facts
				}
			/>
			{evidence.kind === "board" ? (
				<BoardExcerpt
					kind={to.kind}
					text={evidence.text}
					location={evidence.location}
					board={evidence.board}
				/>
			) : (
				<div className={cn(s.root, n.thread)}>
					{evidence.location !== undefined && (
						<FigmaPath register="compact" parts={[{ icon: "link", name: evidence.location }]} />
					)}
					{isAvailableReference(author?.person) && (
						<div className={s.inline}>
							<SymbolIcon name="author" />
							<strong>
								<bdi>
									{firstNonBlank(
										author.person.title,
										author.person.nativeLabel,
										author.person.noun.one,
									)}
								</bdi>
							</strong>
						</div>
					)}
					{evidence.quote !== undefined && (
						<blockquote className={cn(s.muted, n.quote, n.excerpt)} dir="auto">
							{evidence.quote}
						</blockquote>
					)}
					<blockquote className={n.excerpt} dir="auto">
						{evidence.text}
					</blockquote>
					{replies && (
						<div className={cn(s.inline, n.replies, s.muted)}>
							<SymbolIcon name="reply" size={14} />
							<span>
								{formatNumber(replies.count)} {replies.count === 1 ? "reply" : "replies"}
							</span>
							{replyTime && <Timestamp at={replyTime} />}
						</div>
					)}
				</div>
			)}
		</div>
	);
}

export const citations = {
	/** The selection records relationships and order. The editor does not supply canvas coordinates. */
	Selection({ byId, section, selectedId, annotation }) {
		function label(id: string | undefined) {
			const entry = hasText(id) ? byId.get(id) : undefined;
			if (!entry) {
				return;
			}
			return hasText(entry.text) ? (
				<bdi>{entry.text}</bdi>
			) : (
				<ItemReference to={entry.element} level="named" interactive={false} />
			);
		}
		return (
			<JamCanvas>
				{section.element.id === selectedId && (
					<>
						<strong>Cited section</strong>
						{annotation}
					</>
				)}
				<JamSection name={firstNonBlank(section.text)}>
					<ul className="grid min-w-0 grid-cols-[repeat(auto-fit,minmax(min(100%,13rem),1fr))] items-start gap-3">
						{Array.from(byId.values(), ({ element, text, parentId, fromId, toId }) => {
							if (element.id === section.element.id) {
								return null;
							}
							const selected = element.id === selectedId;
							const parent = parentId === section.element.id ? undefined : label(parentId);
							const from = label(fromId);
							const to = label(toId);
							return (
								<li
									key={element.id}
									className={cn(
										"grid min-w-0 grid-cols-1 gap-1",
										selected && "rounded-md outline-2 outline-offset-4 outline-ring",
									)}
								>
									{selected && <strong>Cited element</strong>}
									{parent !== undefined && <span>In {parent}</span>}
									{from && <span>From {from}</span>}
									{hasText(text) ? (
										<BoardEntry kind={element.kind} text={text} register="native" />
									) : (
										<ItemReference to={element} level="named" interactive={false} />
									)}
									{to && <span>To {to}</span>}
									{selected && annotation}
								</li>
							);
						})}
					</ul>
				</JamSection>
			</JamCanvas>
		);
	},
} satisfies CitationViews;
