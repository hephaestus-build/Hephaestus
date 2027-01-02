import { InfoIcon, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import { TipPopover } from "@/components/patterns/content/TipPopover";
import { FOCUS_RING } from "@/components/ui/focus";
import { PopoverTitle } from "@/components/ui/popover";

export interface InfoTipProps {
	/** Names the button and the explanation it opens, and heads the panel: "About your figures". */
	label: string;
	/**
	 * What this (i) belongs to, after the label in the button's name only, where a page repeats the
	 * same (i) once per card: "How this feedback resolves: <the card's headline>". The panel keeps
	 * the short label as its heading.
	 */
	nameContext?: string;
	/**
	 * The answer in one sentence, the panel's first line in the foreground's ink. With it the panel
	 * leads with the answer instead of the label, and `children` adds at most two or three short
	 * lines; the whole panel stays under about 40 words.
	 */
	lead?: string;
	/** The explanation the page keeps out of its running text, best as {@link InfoLines}. */
	children?: ReactNode;
	className?: string;
}

/** One line of an (i) panel: its key term, in bold, then what it says; a second term may follow. */
export interface InfoLine {
	term: string;
	text: string;
	second?: { term: string; text: string };
	/** A colour sample in front of the line, for a legend: a text colour the sample paints with. */
	swatchClass?: string;
	/** The icon of the control the line explains, in front of it, so the reader matches the two. */
	icon?: LucideIcon;
}

/**
 * The lines of an (i) panel as short paragraphs, each led by its key term in bold, so the panel reads
 * at a glance and not as one block. A legend line starts with its colour, which its words also name;
 * a line about a control starts with the control's icon, which its term names.
 */
export function InfoLines({ lines }: { lines: readonly InfoLine[] }) {
	return lines.map(({ icon: Icon, ...line }) => (
		<p key={line.term} className="flex gap-2">
			{Icon !== undefined && (
				<Icon aria-hidden className="mt-1 size-3.5 shrink-0 text-foreground" />
			)}
			{line.swatchClass !== undefined && (
				<span
					aria-hidden
					className={cn("mt-1.5 h-2 w-4 shrink-0 rounded-sm bg-current", line.swatchClass)}
				/>
			)}
			<span>
				<strong className="font-semibold text-foreground">{line.term}</strong> {line.text}
				{line.second && (
					<>
						{" "}
						<strong className="font-semibold text-foreground">{line.second.term}</strong>{" "}
						{line.second.text}
					</>
				)}
			</span>
		</p>
	));
}

/**
 * An (i) button beside a heading or a figure. Its panel explains what the page keeps out of its running text.
 *
 * **Use it** for an explanation that some readers need once: how a figure is counted, what a legend means.
 * **Not for** what a reader must know to act: put that sentence on the page. Not for the name of an icon button: use `Tooltip`. Not for a status: use `StatusIcon`.
 *
 * The panel opens on hover, a press, a tap, Enter or Space, and Escape returns focus to the button.
 * `label` names the button and heads the panel. With `lead`, the panel starts with the answer. Keep the
 * whole panel under about 40 words, best as `InfoLines`.
 */
export function InfoTip({ label, nameContext, lead, children, className }: InfoTipProps) {
	return (
		<TipPopover
			align="start"
			trigger={
				<button
					type="button"
					aria-label={nameContext === undefined ? label : `${label}: ${nameContext}`}
					className={cn(
						// 24 px drawn, as WCAG 2.2 SC 2.5.8 asks, and not widened by a pseudo-element: the
						// legend's (i) ends its row, where a wider target would push the page sideways.
						"-my-1.5 inline-flex size-6 shrink-0 cursor-help items-center justify-center rounded-full align-middle text-muted-foreground hover:text-foreground data-open:text-foreground",
						FOCUS_RING,
						className,
					)}
				/>
			}
			content={
				<div className="flex flex-col gap-2 text-muted-foreground">
					{/* The answer first; a panel without one keeps its label as the heading. */}
					{lead === undefined ? (
						<PopoverTitle render={<p />} className="font-semibold text-foreground">
							{label}
						</PopoverTitle>
					) : (
						<>
							<PopoverTitle className="sr-only">{label}</PopoverTitle>
							<p className="font-semibold text-foreground">{lead}</p>
						</>
					)}
					{children}
				</div>
			}
		>
			<InfoIcon aria-hidden className="size-3.5" />
		</TipPopover>
	);
}
