import { MessageSquareOffIcon } from "lucide-react";
import type { ReactNode } from "react";

import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";

export interface RequestUnavailableProps {
	/** The way on: the reader's own conversation. */
	action?: ReactNode;
}

/**
 * A link to one request that the reader cannot open. An unknown request, another account's request
 * and a request the reader lost access to all show this one view, so the view tells nobody which of
 * them it was.
 */
export function RequestUnavailable({ action }: RequestUnavailableProps) {
	return (
		<Empty>
			<EmptyHeader>
				<EmptyMedia variant="icon">
					<MessageSquareOffIcon />
				</EmptyMedia>
				<EmptyTitle>We could not open this request</EmptyTitle>
				<EmptyDescription>The link may be wrong, or the request is not yours.</EmptyDescription>
			</EmptyHeader>
			{action !== undefined && <EmptyContent>{action}</EmptyContent>}
		</Empty>
	);
}
