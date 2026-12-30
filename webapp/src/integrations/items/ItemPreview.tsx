import { cn } from "cn";
import { Suspense } from "react";
import type { NativeProps } from "@/integrations/native";
import { useArtwork } from "@/integrations/registry";
import { asDate, formatDateTime } from "@/lib/dates";
import { isRemovedReference } from "@/lib/item-reference";
import { presentation } from "./presentation";
import s from "@/integrations/NativeSurface.module.css";

function Context({ to, facts }: NativeProps) {
	const Mark = presentation(to).mark;
	const at = asDate(facts?.at);
	return (
		<span
			className={cn("flex flex-wrap items-center gap-x-2 gap-y-1 text-xs wrap-anywhere", s.meta)}
		>
			{Mark && <Mark size={14} aria-hidden />}
			<bdi>{to.origin.name}</bdi>
			{to.origin.host !== undefined && <bdi dir="ltr">{to.origin.host}</bdi>}
			{at && <time dateTime={at.toISOString()}>{formatDateTime(at)}</time>}
		</span>
	);
}

/** A read-only native preview. Navigation and copying belong to the enclosing reference. */
export function ItemPreview({ to, facts }: NativeProps) {
	const View = useArtwork(isRemovedReference(to) ? undefined : to.origin.provider)?.preview;
	if (isRemovedReference(to)) {
		return <span>Removed</span>;
	}

	return (
		<div
			className={cn(s.frame, s.paper, "grid min-w-0 gap-3 border text-start")}
			data-source={to.origin.provider}
		>
			<Context to={to} facts={facts} />
			{View ? (
				<Suspense fallback={<bdi>{to.title ?? to.nativeLabel ?? to.noun.one}</bdi>}>
					<View to={to} facts={facts} />
				</Suspense>
			) : (
				<bdi className="wrap-anywhere">{to.title ?? to.nativeLabel ?? to.noun.one}</bdi>
			)}
		</div>
	);
}

export function Citation({ to, facts }: NativeProps) {
	const View = useArtwork(
		isRemovedReference(to) || !facts?.evidence ? undefined : to.origin.provider,
	)?.evidence;
	if (isRemovedReference(to) || !facts?.evidence) {
		return <span>Excerpt unavailable</span>;
	}

	return (
		<figure
			data-agent-hidden
			className={cn(s.frame, s.paper, "grid min-w-0 gap-3 border text-start")}
			data-source={to.origin.provider}
		>
			<Context to={to} facts={facts} />
			{View ? (
				<Suspense
					fallback={
						<blockquote className="wrap-anywhere whitespace-pre-wrap">
							{facts.evidence.text}
						</blockquote>
					}
				>
					<View to={to} facts={facts} />
				</Suspense>
			) : (
				<blockquote className="wrap-anywhere whitespace-pre-wrap">{facts.evidence.text}</blockquote>
			)}
			<figcaption className="sr-only">Excerpt. The rest of the work is omitted.</figcaption>
		</figure>
	);
}
