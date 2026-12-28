import type { ReactNode } from "react";
import type { SavedCase } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { formatDateTime } from "@/lib/dates";
import { caseLimitation } from "./calibration";

export function SavedWork({
	saved,
	limitations,
	title,
}: {
	saved: SavedCase;
	limitations: string[];
	title?: string;
}) {
	return (
		<Section
			level={3}
			size="sm"
			title={title ?? `Work ${saved.itemId}`}
			description={`${saved.itemVersion} · Captured ${formatDateTime(saved.capturedAt)} · Expires by ${formatDateTime(saved.expiresAt)}`}
		>
			{saved.note !== undefined && <p className="whitespace-pre-wrap">Your note: {saved.note}</p>}
			{saved.noteEditedAt && <p>Note last edited {formatDateTime(saved.noteEditedAt)}</p>}
			{limitations.map((code) => (
				<p key={code}>{caseLimitation(code)}</p>
			))}
		</Section>
	);
}

export function SideBySide({ children }: { children: ReactNode }) {
	return (
		<div className="@container">
			<div className="grid gap-5 @lg:grid-cols-[repeat(auto-fit,minmax(14rem,1fr))]">
				{children}
			</div>
		</div>
	);
}
