import { SearchXIcon, InboxIcon } from "lucide-react";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { Button } from "@/components/ui/button";
import type { WorkKind } from "./grammar";

type EmptyResult = { type: "filtered"; clear: () => void } | { type: "first"; kind?: WorkKind };

/** An empty successful read. A refused or failed read has its own message. */
export function WorkEmpty({ result }: { result: EmptyResult }) {
	if (result.type === "filtered") {
		return (
			<EmptyState
				title="No work matches your filters"
				icon={<SearchXIcon aria-hidden />}
				action={
					<Button variant="outline" onClick={result.clear}>
						Clear filters
					</Button>
				}
			/>
		);
	}
	return (
		<EmptyState
			icon={<InboxIcon aria-hidden />}
			title={`No ${result.kind?.name.many ?? "work"} yet`}
		/>
	);
}
