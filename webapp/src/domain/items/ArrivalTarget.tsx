import { createContext, use, useEffect, useRef, type ReactElement } from "react";
import { ConversationIcon } from "@/components/icons/concept-icons";
import { ArrivalHighlight } from "@/components/patterns/details/ArrivalHighlight";
import { Button } from "@/components/ui/button";
import type { ItemLinks } from "@/domain/integrations/contract/define-integration";

export const ItemPartLink = createContext<ItemLinks["partLink"]>(undefined);
/** Asks Hephaestus about one part of the open work. Absent where the reader cannot ask. */
export const AskAboutPart = createContext<((part: string) => void) | undefined>(undefined);
export interface Arrival {
	part: "COMMENT" | "DESCRIPTION" | "MESSAGE" | "PASSAGE";
	id: string;
}

export const ItemArrival = createContext<Arrival | undefined>(undefined);

export function ArrivalTarget({ part, id, children }: Arrival & { children: ReactElement }) {
	const target = use(ItemArrival);
	const content =
		part === "COMMENT" && id.trim() !== "" ? (
			<>
				{children}
				<AskAboutComment id={id} />
			</>
		) : (
			children
		);
	if (target?.part !== part || target.id !== id || id.trim() === "") {
		return content;
	}
	return <ArrivalMark key={id}>{content}</ArrivalMark>;
}

function AskAboutComment({ id }: { id: string }) {
	const ask = use(AskAboutPart);
	return (
		ask && (
			<Button
				variant="ghost"
				size="sm"
				className="mt-1 print:hidden"
				onClick={() => ask(`comment:${id}`)}
				data-agent-confirm="Opens your conversation with Hephaestus and marks its answers read."
			>
				<ConversationIcon data-icon="inline-start" aria-hidden />
				Ask Hephaestus
			</Button>
		)
	);
}

function ArrivalMark({ children }: { children: ReactElement }) {
	const ref = useRef<HTMLDivElement>(null);
	useEffect(() => {
		// The level sets focus when it opens. Scroll after that without stealing focus.
		const frame = requestAnimationFrame(() => ref.current?.scrollIntoView({ block: "center" }));
		return () => cancelAnimationFrame(frame);
	}, []);
	return (
		<div ref={ref} className="relative min-w-0 rounded-md">
			<ArrivalHighlight />
			{children}
		</div>
	);
}
