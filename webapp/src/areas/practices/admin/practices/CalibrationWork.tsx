import type { ReactNode } from "react";
import type { SavedCase } from "@/api/types.gen";
import { formatDateMinute, formatShortDay } from "@/lib/dates";
import { caseLimitation } from "./calibration";

export function SavedWork({
	saved,
	limitations,
	inline = false,
}: {
	saved: SavedCase;
	limitations: string[];
	inline?: boolean;
}) {
	return (
		<div className="space-y-2">
			{!inline && <h3 className="font-medium">Work {saved.itemId}</h3>}
			<p className="text-xs text-muted-foreground">
				{saved.itemVersion} · Captured {formatDateMinute(saved.capturedAt)} · kept until{" "}
				{formatShortDay(saved.expiresAt)}
			</p>
			{saved.note !== undefined && (
				<p className="whitespace-pre-wrap">
					<span className="block text-xs text-muted-foreground">Your note</span>
					{saved.note}{" "}
					{saved.noteEditedAt && (
						<span className="block text-xs text-muted-foreground">
							Edited {formatDateMinute(saved.noteEditedAt)}
						</span>
					)}
				</p>
			)}

			{limitations.map((code) => (
				<p key={code}>{caseLimitation(code)}</p>
			))}
		</div>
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
